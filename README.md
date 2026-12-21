# SkyPilot

Agent mobile de pilotage d'écran avec **bulle flottante**, **curseur animé** et
**modèles d'IA personnalisés** appelés via une API compatible OpenAI.

SkyPilot tourne en superposition au-dessus des autres applications : il observe
l'écran actif, exécute des gestes tactiles (clic, défilement, saisie) et pilote
l'appareil à partir d'une consigne en langage naturel ou dictée à la voix.
Les clés d'API (Arena AI, Groq, OpenRouter, Gemini, fournisseur perso) sont
saisies directement sur l'appareil et stockées chiffrées dans le
**Android Keystore** — elles ne sont jamais embarquées dans l'APK.

## Cible de cette build (votre appareil)

Cette branche est configurée pour un appareil précis, d'après le rapport
**DevCheck** fourni :

| Élément            | Valeur                                                   |
| ------------------ | -------------------------------------------------------- |
| Appareil           | Acer Chromebook R11 (CB5-132T, C738T) / Google C738T     |
| Système            | Android 9 (Pie), build R103-14816.131.0                  |
| SoC / GPU          | Intel N3160 — HD Graphics 400 (Braswell)                 |
| Architecture       | **i686 / x86 (32-bit)**                                  |
| ABIs supportés     | `x86`, `armeabi-v7a`, `armeabi`                          |
| RAM / Stockage     | 4 Go / 16 Go                                             |

> ⚠️ **Important** : cet appareil est en **x86 32-bit**. Il ne supporte **pas**
> `x86_64` ni `arm64-v8a`. Un APK « classique » (arm64) ne s'installera donc
> pas. `app/build.gradle.kts` restreint donc l'ABI packagé à **`x86`** pour que
> l'APK s'installe et tourne nativement sur le Chromebook.

## Fonctionnalités

- Bulle flottante + curseur lumineux animé en superposition (`SYSTEM_ALERT_WINDOW`).
- Service d'accessibilité pour observer l'UI et exécuter des gestes.
- Boucle d'agent (`AgentLoopEngine`) avec profils de modèles personnalisés.
- Historique des sessions (Room) et préférences (DataStore).
- Sélection de modèles et saisie vocale (dictée).

## Build via GitHub Actions (recommandé)

Le binaire est compilé automatiquement dans le cloud — aucune installation
Android requise sur votre machine.

1. Le workflow [`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml)
   se déclenche à chaque `push` sur cette branche (et manuellement via
   *Actions → Build SkyPilot APK → Run workflow*).
2. Il installe le SDK Android (API 37), génère une clé de signature éphémère,
   compile la **release signée en ABI x86**, puis publie l'APK dans une
   **GitHub release**.
3. Téléchargez l'APK depuis l'onglet **Releases** du dépôt :
   `skypilot-x86-release.apk`.

## Compiler en local

Pré-requis : JDK 21, Android SDK avec `platforms;android-37.0` et
`build-tools;37.0.0`, et la variable d'environnement `ANDROID_HOME` définie.

```bash
# Signature release (générez votre propre keystore)
export KEYSTORE_PATH="$PWD/my-upload-key.jks"
export STORE_PASSWORD="****"
export KEY_PASSWORD="****"
# KEY_ALIAS doit valoir "upload" (voir app/build.gradle.kts)

chmod +x gradlew
./gradlew assembleRelease --no-daemon
# Sortie : app/build/outputs/apk/release/app-release.apk
```

Pour une build debug (clé de debug auto-générée) :

```bash
./gradlew assembleDebug --no-daemon
```

## Installer sur le Chromebook

Activez le **mode développeur / débogage USB** sur le Chromebook, puis :

```bash
adb install skypilot-x86-release.apk
```

Au premier lancement, accordez les permissions **Superposition**,
**Accessibilité** et (si dictée) **Micro**. Configurez ensuite votre fournisseur
d'IA dans l'onglet **Modèles**.

## Structure du dépôt

```
app/src/main/java/com/example/
├── MainActivity.kt            # Écran principal (Compose)
├── SkyPilotApp.kt             # Application + démarrage de l'agent
├── agent/AgentLoopEngine.kt   # Boucle de pilotage
├── data/                      # db (Room), network, prefs, security, repository
├── service/                   # Bulle flottante, curseur, accessibilité
└── ui/                        # Écrans et composants Compose
```

## Configuration du projet

| Paramètre     | Valeur              |
| ------------- | ------------------- |
| `compileSdk`  | API 37 (Android 17) |
| `targetSdk`   | 37                  |
| `minSdk`      | 24                  |
| `abiFilters`  | `x86` (device-tuned)|
| `applicationId` | `com.aistudio.skypilot.vxkqzr` |

Clés d'API : renseignez `.env` (ignoré par git) ou utilisez l'onglet
**Modèles** dans l'app. `.env.example` documente les variables attendues.
