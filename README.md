# Lecteur Audio — version Windows (portage de la R90)

Même interface (Jetpack Compose → Compose Multiplatform Desktop), même code pour YouTube Music, SoundCloud,
pCloud (WebDAV), SMB et FTP. Seuls les éléments propres à Android ont été remplacés :

| Android | Windows |
|---|---|
| ExoPlayer / Media3 / PlaybackService | `DesktopPlayer` + **libmpv** (Opus, FLAC, HLS…, vitesse + pitch indépendants via rubberband) |
| DataSource Media3 (Range, SMB, FTP, WebDAV) | `LocalStreamServer` (proxy 127.0.0.1) |
| MediaStore | parcours du dossier « Musique » + tags (jaudiotagger) |
| EncryptedSharedPreferences | fichiers JSON dans `%APPDATA%\LecteurAudio\prefs` protégés par DPAPI |
| WebView de connexion | collage du cookie (YouTube Music) / du jeton (SoundCloud) |
| Retour Android | touche Échap ; Espace = lecture/pause ; Ctrl+←/→ = ∓10 s |
| Android Auto, notification, égaliseur système | non applicables (égaliseur → ouvre les réglages son de Windows) |

## Compiler (GitHub Actions, comme pour l'APK)
1. Mets le contenu de ce dossier à la racine d'un dépôt GitHub.
2. Actions → **Build Windows** → Run workflow.
3. Télécharge l'artefact `LecteurAudio-Windows-portable` (zip) : dézippe, lance `LecteurAudio.exe`.
   `libmpv-2.dll` est téléchargé et embarqué automatiquement par le workflow.

Données et journal : `%APPDATA%\LecteurAudio` (fichier `lecteur.log`).
Licence : NewPipeExtractor est en GPLv3 → le projet publié doit l'être aussi (comme pour l'APK).
