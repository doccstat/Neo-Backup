// SPDX-License-Identifier: AGPL-3.0-or-later
plugins { alias(libs.plugins.android.application) }
android {
    namespace = "org.neobackup.profilefixture"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig { minSdk = 26; targetSdk = 36 }
}
