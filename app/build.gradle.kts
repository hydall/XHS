import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/*
 * Подпись.
 *
 * Обновление ставится поверх уже установленного лаунчера только тогда, когда обе
 * сборки подписаны одним и тем же ключом. Debug-ключ Android генерирует сам, свой
 * на каждой машине и на каждом раннере CI, поэтому debug-сборки друг друга не
 * обновляют — их можно только удалить и поставить заново.
 *
 * Ключ лежит в `signing/xmb.jks` и одинаков для всех сборок — и локальных, и тех,
 * что собирает GitHub Actions, и debug, и release. Он лежит прямо в репозитории,
 * потому что это домашний лаунчер, а не приложение из Play: цена такого решения —
 * ключ видит любой, кто видит репозиторий, зато обновления просто ставятся.
 *
 * Свой ключ подставляется поверх бандла, менять сборку для этого не нужно:
 *   · `signing/keystore.properties` (не коммитится) —
 *      storeFile / storePassword / keyAlias / keyPassword;
 *   · или переменные окружения XMB_KEYSTORE_FILE, XMB_KEYSTORE_PASSWORD,
 *     XMB_KEY_ALIAS, XMB_KEY_PASSWORD — для секретов GitHub Actions.
 * Порядок: переменные окружения → keystore.properties → ключ из репозитория.
 */
val bundledKeystore = rootProject.file("signing/xmb.jks")
val localKeystoreProps = Properties().apply {
    val file = rootProject.file("signing/keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun signingValue(key: String, env: String, fallback: String): String =
    System.getenv(env)?.takeIf { it.isNotBlank() }
        ?: localKeystoreProps.getProperty(key)?.takeIf { it.isNotBlank() }
        ?: fallback

val keystoreFile = file(signingValue("storeFile", "XMB_KEYSTORE_FILE", bundledKeystore.absolutePath))
val keystorePassword = signingValue("storePassword", "XMB_KEYSTORE_PASSWORD", "xmblauncher")
val keystoreAlias = signingValue("keyAlias", "XMB_KEY_ALIAS", "xmb")
val keystoreKeyPassword = signingValue("keyPassword", "XMB_KEY_PASSWORD", keystorePassword)

/*
 * versionCode растёт сам — это число коммитов в ветке. Android не ставит поверх
 * сборку со старым versionCode, а руками его никто не поднимал: он так и стоял на
 * единице, и одна сборка не считалась обновлением другой.
 *
 * Клон без истории (`fetch-depth: 1` у actions/checkout) даёт единицу и откатил бы
 * версию назад, поэтому в workflow история выкачивается целиком. Если git недоступен
 * вовсе — остаётся 1, как было.
 */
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
val xmbVersionCode = maxOf(commitCount, 1)

android {
    namespace = "com.xhl.xmb"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.xhl.xmb"
        minSdk = 24
        targetSdk = 35
        versionCode = xmbVersionCode
        versionName = "1.0.$xmbVersionCode"
    }

    signingConfigs {
        create("xmb") {
            storeFile = keystoreFile
            storePassword = keystorePassword
            keyAlias = keystoreAlias
            keyPassword = keystoreKeyPassword
            // Начиная с Android 7 (minSdk 24) хватает v2/v3; v1 оставлен как
            // запасной путь для установщиков, которые всё ещё смотрят на него.
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("xmb")
        }
        // Тем же ключом, чтобы debug-сборка обновлялась поверх release и наоборот.
        debug {
            signingConfig = signingConfigs.getByName("xmb")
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

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
}
