package pl.wrzuta

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.Dns
import okhttp3.OkHttpClient

/** Which kind of address the app uses to reach YouTube. */
internal enum class IpFamily { ANY, V6, V4 }

/**
 * One HTTP client for both the extractor and the player.
 *
 * On mobile data many subscribers share one public IPv4 address (carrier-grade NAT), and YouTube
 * often answers such an address with "Sign in to confirm you're not a bot". The phone's IPv6
 * address on the same network is its own and is usually not blocked, so after a bot check the app
 * retries over the other address family. The player must use the same family as the extraction:
 * googlevideo URLs are bound to the address that requested them.
 */
internal object YouTubeRoute {
    /** Family picked after a bot check; it holds until the phone changes network. */
    @Volatile var family: IpFamily = IpFamily.ANY
        private set

    /** Family that requests on the current thread use, while a fallback is being tried. */
    private val trying = ThreadLocal<IpFamily?>()

    private val dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            // Other servers (Piped, Invidious) may exist only on the other address family.
            if (!youtubeHost(hostname)) return all
            val wanted = trying.get() ?: family
            val chosen = filterFamily(all, wanted)
            if (chosen.isEmpty()) throw UnknownHostException("$hostname has no ${wanted.name} address on this network")
            return chosen
        }
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .dns(dns)
        .callTimeout(18, TimeUnit.SECONDS)
        .connectionPool(okhttp3.ConnectionPool(8, 5, TimeUnit.MINUTES))
        .retryOnConnectionFailure(true)
        .build()

    /** Player downloads: no overall call limit, a long video is read in many requests. */
    val playerClient: OkHttpClient = client.newBuilder()
        .callTimeout(0, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .connectionPool(okhttp3.ConnectionPool(4, 1, TimeUnit.MINUTES))
        .build()

    /** Counts network switches, so that a refused video can be tried again on the new address. */
    val changes = MutableStateFlow(0)

    @Volatile private var blockedUntil = 0L

    /** Every address was refused a moment ago; asking YouTube again now would only prolong the block. */
    val recentlyBlocked get() = System.currentTimeMillis() < blockedUntil

    fun blocked() {
        blockedUntil = System.currentTimeMillis() + 5 * 60_000L
    }

    fun accepted() {
        blockedUntil = 0
    }

    /** Families to try after a bot check, the current one excluded. */
    fun alternatives(): List<IpFamily> = listOf(IpFamily.V6, IpFamily.V4).filter { it != family }

    /** Runs [block] with requests on this thread limited to [candidate]; keeps it if it works. */
    fun <T> using(candidate: IpFamily, block: () -> T): T {
        // An idle connection opened over the other family would be reused without a DNS lookup.
        evict()
        trying.set(candidate)
        try {
            val result = block()
            family = candidate
            evict()
            return result
        } finally {
            trying.remove()
        }
    }

    /** The phone moved to another network (for example from mobile data to Wi-Fi): start fresh. */
    fun networkChanged() {
        blockedUntil = 0
        Mirrors.networkChanged()
        changes.update { it + 1 }
        if (family == IpFamily.ANY) return
        family = IpFamily.ANY
        evict()
    }

    private fun evict() {
        client.connectionPool.evictAll()
        playerClient.connectionPool.evictAll()
    }
}

internal fun youtubeHost(host: String) =
    listOf("youtube.com", "googlevideo.com", "googleapis.com", "ytimg.com").any { host == it || host.endsWith(".$it") }

internal fun filterFamily(addresses: List<InetAddress>, family: IpFamily): List<InetAddress> = when (family) {
    IpFamily.ANY -> addresses
    IpFamily.V6 -> addresses.filterIsInstance<Inet6Address>()
    IpFamily.V4 -> addresses.filterIsInstance<Inet4Address>()
}

/**
 * YouTube refused this network's address ("confirm you're not a bot"). NewPipe recognises only the
 * English reason; with Polish metadata the same refusal arrives as ContentNotAvailableException
 * "LOGIN_REQUIRED: ... nie jesteś botem", so the reason text is checked here as well.
 */
internal fun botCheck(error: Throwable): Boolean {
    var cause: Throwable? = error
    while (cause != null) {
        if (cause is org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException) return true
        if (cause is org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException &&
            botReason(cause.message.orEmpty())) return true
        cause = cause.cause.takeIf { it !== cause }
    }
    return false
}

private val botWord = Regex("""\bbot""", RegexOption.IGNORE_CASE)

internal fun botReason(message: String): Boolean =
    message.contains("LOGIN_REQUIRED", ignoreCase = true) && botWord.containsMatchIn(message)
