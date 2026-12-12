import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.5.0"
    kotlin("plugin.serialization") version "2.5.0"
    id("org.jlleitschuh.gradle.ktlint") version "15.0.1"
    `maven-publish`
    signing
}

repositories {
    mavenCentral()
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    api("com.squareup.okhttp3:okhttp:5.5.1")
    testImplementation(kotlin("test"))
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
        allWarningsAsErrors = true
    }
    sourceSets {
        main { kotlin.srcDir("src/generated/kotlin") }
        // The examples compile with the tests, so CI keeps them working.
        test { kotlin.srcDir("examples") }
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    withSourcesJar()
    withJavadocJar()
}

ktlint {
    // Generated code is checked by the compiler and the tests, not for style.
    filter {
        exclude { it.file.path.contains("/generated/") }
    }
}

tasks.test {
    useJUnitPlatform()
    systemProperty("sdk.version", project.version.toString())
}

tasks.jar {
    manifest {
        attributes(
            "Implementation-Title" to "Click Ambassador Kotlin SDK",
            "Implementation-Version" to project.version,
            "Implementation-Vendor" to "Click Ambassador",
            "Automatic-Module-Name" to "com.clickambassador.sdk",
        )
    }
}

// ./gradlew example -Pname=PublicMarketplace
tasks.register<JavaExec>("example") {
    group = "application"
    description = "Runs one of the examples: -Pname=PublicMarketplace | Business | Creator"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = (findProperty("name") ?: "PublicMarketplace").toString()
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
            pom {
                name = "Click Ambassador Kotlin SDK"
                description = "The official Kotlin SDK for the Click Ambassador API."
                url = "https://clickambassador.com/developers"
                licenses {
                    license {
                        name = "MIT License"
                        url = "https://opensource.org/licenses/MIT"
                    }
                }
                developers {
                    developer {
                        name = "Click Ambassador"
                        email = "support@clickambassador.com"
                        organization = "Click Ambassador"
                        organizationUrl = "https://clickambassador.com"
                    }
                }
                scm {
                    url = "https://github.com/clickambassador/clickambassador-kotlin"
                    connection = "scm:git:https://github.com/clickambassador/clickambassador-kotlin.git"
                    developerConnection = "scm:git:https://github.com/clickambassador/clickambassador-kotlin.git"
                }
            }
        }
    }
    repositories {
        // A local directory in Maven layout; release.yml zips it for the Central Portal.
        maven {
            name = "CentralStaging"
            url = uri(layout.buildDirectory.dir("central-staging"))
        }
        // Used by release.yml with the workflow's own GITHUB_TOKEN.
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/clickambassador/clickambassador-kotlin")
            credentials {
                username = System.getenv("GITHUB_ACTOR")
                password = System.getenv("GITHUB_TOKEN")
            }
        }
    }
}

// Signs only when release.yml is given a key (Maven Central wants signatures; nothing else does).
signing {
    val key = System.getenv("MAVEN_GPG_PRIVATE_KEY")
    if (!key.isNullOrBlank()) {
        useInMemoryPgpKeys(key, System.getenv("MAVEN_GPG_PASSPHRASE") ?: "")
        sign(publishing.publications["maven"])
    }
}
