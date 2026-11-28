// 根项目构建脚本
buildscript {
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
    }
    dependencies {
        // AGP 9 内置了 Kotlin 支持。这里把 Kotlin 版本固定下来，
        // 保证它和 Compose 编译器插件（libs.versions.toml 里的 kotlin）版本完全一致。
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.10")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
