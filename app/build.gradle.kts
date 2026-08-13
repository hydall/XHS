import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/*
 * Signing.
 *
 * An update installs over an installed launcher only when both builds are signed
 * with the same key. Android makes up the debug key itself, a different one on
 * every machine and every CI runner, which is why debug builds never update one
 * another — they can only be removed and installed again.
 *
 * The key is no longer in the repository; it is handed in from outside:
 *   · the environment variables XMB_KEYSTORE_FILE, XMB_KEYSTORE_PASSWORD,
 *     XMB_KEY_ALIAS, XMB_KEY_PASSWORD — this is how the Actions secrets arrive;
 *   · or `signing/keystore.properties` (not committed) —
 *      storeFile / storePassword / keyAlias / keyPassword.
 * In that order: environment variables first, then keystore.properties.
 *
 * With no key at all a debug build is signed with Android's own and goes on as
 * usual, while a release build stops — see the check on packageRelease below.
 */
val localKeystoreProps = Properties().apply {
    val file = rootProject.file("signing/keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun signingValue(key: String, env: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() }
        ?: localKeystoreProps.getProperty(key)?.takeIf { it.isNotBlank() }

val keystoreFile = signingValue("storeFile", "XMB_KEYSTORE_FILE")?.let { file(it) }
val keystorePassword = signingValue("storePassword", "XMB_KEYSTORE_PASSWORD")
val keystoreAlias = signingValue("keyAlias", "XMB_KEY_ALIAS")
val keystoreKeyPassword = signingValue("keyPassword", "XMB_KEY_PASSWORD") ?: keystorePassword
val hasSigningKey = keystoreFile?.exists() == true &&
    keystorePassword != null && keystoreAlias != null

/*
 * versionCode grows on its own: the number of commits in the branch on top of a
 * fixed base. The base is there because the history of the repository was
 * squashed into a single commit — without it the count would start again at one,
 * and Android will not install a build whose versionCode is below the installed
 * one. 111 is the versionCode the last build of the original history reached, so
 * the first release after the squash comes out at 112 and updates still install.
 *
 * A clone without history (`fetch-depth: 1` on actions/checkout) yields one, so
 * the workflow fetches the history whole. Where git is not to be had at all the
 * count falls back to the base plus one, which still does not go backwards.
 */
val versionCodeBase = 111
val commitCount: Int = if (rootProject.file(".git").exists()) {
    runCatching {
        providers.exec {
            commandLine("git", "rev-list", "--count", "HEAD")
            setWorkingDir(rootDir)
            isIgnoreExitValue = true
        }.standardOutput.asText.get().trim().toIntOrNull() ?: 0
    }.getOrDefault(0)
} else {
    0
}
val xmbVersionCode = versionCodeBase + maxOf(commitCount, 1)

android {
    namespace = "com.xhl.xmb"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.xhl.xmb"
        minSdk = 24
        targetSdk = 35
        versionCode = xmbVersionCode
        // The release workflow puts the build's tag here; locally it stays 1.0.<code>.
        versionName = System.getenv("XMB_VERSION_NAME")?.takeIf { it.isNotBlank() }
            ?: "1.0.$xmbVersionCode"
    }

    signingConfigs {
        if (hasSigningKey) {
            create("xmb") {
                storeFile = keystoreFile
                storePassword = keystorePassword
                keyAlias = keystoreAlias
                keyPassword = keystoreKeyPassword
                // v1 (the signature inside META-INF) is only wanted below Android 7,
                // and minSdk here is 24 — AGP does not make one at that minSdk even
                // if asked.
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("xmb")
        }
        // The same key, so a debug build updates over a release one and back.
        // With no key Android's own is left, so debug builds without secrets.
        debug {
            signingConfigs.findByName("xmb")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

/*
 * With no key AGP quietly leaves an app-release-unsigned.apk instead, and that is
 * found out on the phone, at install time. Let it break here — at packaging, the
 * point up to which nothing has been signed anyway.
 */
tasks.matching { it.name.startsWith("package") && it.name.endsWith("Release") }.configureEach {
    doFirst {
        if (!hasSigningKey) {
            error(
                """
                There is nothing to sign the release build with: no key in the
                environment, and none in signing/keystore.properties.

                Locally — signing/keystore.properties (it is in .gitignore):
                    storeFile=/path/to/xmb.jks
                    storePassword=…
                    keyAlias=…
                    keyPassword=…

                In GitHub Actions — the secrets KEYSTORE_BASE64 (`base64 -w0
                xmb.jks`), KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD; the
                workflow spreads them into XMB_KEYSTORE_FILE /
                XMB_KEYSTORE_PASSWORD / XMB_KEY_ALIAS / XMB_KEY_PASSWORD itself.

                To build without signing at all, build debug: ./gradlew assembleDebug
                """.trimIndent(),
            )
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
}
