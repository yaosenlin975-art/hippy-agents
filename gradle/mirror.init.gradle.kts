// 临时 init script：jitpack.io 直连被阻断（连接超时），改用腾讯云 maven-public 镜像（代理 jitpack + central）
// 用法：.\gradlew.bat --no-daemon --console=plain --init-script gradle/mirror.init.gradle.kts assembleDebug
settingsEvaluated {
    dependencyResolutionManagement {
        repositories {
            clear()
            google()
            mavenCentral()
            maven("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/")
        }
    }
}
