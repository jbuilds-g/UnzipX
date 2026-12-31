plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.spotless)
}

spotless {
    kotlin {
        target("app/src/**/*.kt")
        targetExclude("**/build/**/*.kt")
        ktfmt().kotlinlangStyle()
    }
    kotlinGradle {
        target("*.gradle.kts", "app/*.gradle.kts")
        targetExclude("**/build/**/*.kt")
        ktfmt().kotlinlangStyle()
    }
    format("misc") {
        target(".gitignore", "*.md", "gradle/*.toml")
        trimTrailingWhitespace()
        endWithNewline()
    }
}
