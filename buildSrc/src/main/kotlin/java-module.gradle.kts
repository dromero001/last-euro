plugins {
    `java-library`
    groovy
}

group = "io.github.dromero001.lasteuro"

repositories {
    mavenCentral()
}

// Built with Java 25, but the programs run on Java 21 too
java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

// the version catalogue is not generated for buildSrc's own scripts: it is looked up by name
val libs = the<VersionCatalogsExtension>().named("libs")

dependencies {
    testImplementation(platform(libs.findLibrary("spring-boot-dependencies").get()))
    testImplementation(libs.findLibrary("spock-core").get())
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.compileJava {
    options.release = 21
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-parameters")
}

tasks.test {
    useJUnitPlatform()
    maxHeapSize = "512m"
}
