import org.jooq.meta.jaxb.Property

plugins {
    id("java-module")
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.jooq.codegen)
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.spring.boot.dependencies))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jooq")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    jooqCodegen(libs.jooq.meta.extensions)

    testImplementation(libs.spock.spring)
    testImplementation(libs.archunit)
    testImplementation("org.apache.groovy:groovy-json")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.testcontainers:testcontainers-postgresql")
}

// The Java names of tables and columns come from the migrations themselves: no database is needed to compile
jooq {
    configuration {
        generator {
            database {
                name = "org.jooq.meta.extensions.ddl.DDLDatabase"
                properties.add(Property().withKey("scripts").withValue("src/main/resources/db/migration/*.sql"))
                properties.add(Property().withKey("sort").withValue("flyway"))
                properties.add(Property().withKey("defaultNameCase").withValue("lower"))
            }
            target {
                packageName = "io.github.dromero001.lasteuro.service.db"
            }
        }
    }
}

tasks.named("jooqCodegen") {
    inputs.files(fileTree("src/main/resources/db/migration"))
}

// The plugin adds the generated classes to the sources when its task is created, so it is created now and not while Gradle
// is already going through them
val jooqCodegen = tasks.named("jooqCodegen").get()
tasks.compileJava { dependsOn(jooqCodegen) }
