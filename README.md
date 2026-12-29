# FolderVision voor Android-tablets

Foto's en video's bekijken per map. Links blijven je favorieten en mappen staan, rechts zie je de miniaturen of de geopende foto of video.

- Het venster splitsen: twee kanten met elk een eigen hoofdmap, map en weergave. Naast elkaar als de tablet dwars ligt, onder elkaar als hij rechtop staat.
- Lange mapnamen lezen: maak de mappenkolom breder, of schuif de mappen opzij.
- Detaillijst met kolommen die je aan en uit kunt zetten, en sorteren per kolom.
- Sterren van 1 tot 5 geven aan een open foto of een hele selectie. Ze staan als XMP in de foto zelf, zoals bij Adobe Bridge en FolderVision voor Mac. Dat kan bij JPG en PNG.
- Filteren op foto's, video's en aantal sterren, en de inhoud van submappen mee tonen.
- Bestanden in één keer hernoemen, met onderdelen zoals in Adobe Bridge, een voorbeeld, presets en ongedaan maken.
- Video's afspelen en spoelen, ook in MP4-bestanden zonder inhoudstafel, zoals sommige camera's ze maken.
- Geen internettoegang, geen tracking. De app leest foto's en video's; voor elke wijziging vraagt Android eerst toestemming. Wil je niet telkens bevestigen, zet dan in Android bij Apps > Speciale app-toegang het beheer van media aan voor FolderVision.
- Android 12 of nieuwer.
- Eigen code (Kotlin, Jetpack Compose), licentie GPL-3.0. Bibliotheken: AndroidX, Media3, Coil, Telephoto en kotlinx.serialization (Apache 2.0).

## Bouwen

`./gradlew :app:testDebugUnitTest :app:assembleRelease` met Java 21 en de Android SDK (platform 37.1).

Voor een getekende APK staat in `signing.properties` (niet in git) `storeFile`, `password` en `alias`. Een update installeert enkel over de vorige versie als ze met dezelfde sleutel getekend is.

## Automatische builds

Bij elke wijziging op `main` test en bouwt GitHub Actions de app en zet de APK bij [Releases](../../releases). Daarvoor is één geheim nodig, `ANDROID_SIGNING`: een tar.gz in base64 met `foldervision.jks` en `signing.properties`. Zonder dat geheim wordt enkel getest.

## Nog niet mogelijk

Sterren voor video's, HEIC, WebP en RAW, verplaatsen of kopiëren tijdens het hernoemen, en XMP-bestanden naast RAW-foto's mee hernoemen.
