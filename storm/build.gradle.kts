plugins {
    id("java-module")
    application
}

// Talks to the service only through HTTP, like a shop would: it cannot see its classes
dependencies {
    implementation(platform(libs.spring.boot.dependencies))
    implementation("tools.jackson.core:jackson-databind")
}

application {
    mainClass = "io.github.dromero001.lasteuro.storm.Storm"
}
