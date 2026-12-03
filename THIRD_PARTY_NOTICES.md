# Third-party notices

- **NewPipe Extractor v0.27.1**, Team NewPipe, GPL-3.0-or-later. Wrzuta uses the upstream release without modifications. The exact corresponding extractor source, upstream notices and build scripts are available from the tagged source archive and included in the CI source artifact. [Source and license](https://github.com/TeamNewPipe/NewPipeExtractor/tree/v0.27.1)
- **AndroidX**, including Compose, Media3 and Room, The Android Open Source Project, Apache License 2.0. [Source and license](https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt)
- **Kotlin**, JetBrains and contributors, and **kotlinx.coroutines**, JetBrains and contributors, Apache License 2.0. [Kotlin source](https://github.com/JetBrains/kotlin) · [Coroutines source](https://github.com/Kotlin/kotlinx.coroutines)
- **Coil**, Coil Contributors, Apache License 2.0. [Source and license](https://github.com/coil-kt/coil/tree/2.7.0)
- **OkHttp and Okio**, Square and contributors, Apache License 2.0. [OkHttp source](https://github.com/square/okhttp) · [Okio source](https://github.com/square/okio)
- **jsoup**, Jonathan Hedley and contributors, MIT. [Source and license](https://github.com/jhy/jsoup)
- **Protocol Buffers**, Google and contributors, BSD 3-Clause. [Source and license](https://github.com/protocolbuffers/protobuf)
- **Rhino**, Mozilla and contributors, MPL 2.0. The upstream source includes the MPL-covered components used here. [Rhino 1.8.1 source and license](https://github.com/mozilla/rhino/tree/Rhino1_8_1_Release)
- **nanojson**, Team NewPipe fork, copyright The nanojson Authors, Apache License 2.0. [Pinned source and license](https://github.com/TeamNewPipe/nanojson/tree/e9d656ddb49a412a5a0a5d5ef20ca7ef09549996)
- **Big Buck Bunny**, © 2008 Blender Foundation, CC BY 3.0. Wrzuta bundles a 640-pixel-wide H.264/AAC transcode and a still frame from the W3C-hosted trailer. [Original trailer](https://media.w3.org/2010/05/bunny/trailer.mp4) · [Project and credits](https://peach.blender.org/about/) · [License](https://creativecommons.org/licenses/by/3.0/)

Run `./gradlew :app:dependencies --configuration debugRuntimeClasspath` for the resolved dependency tree.
