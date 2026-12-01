plugins {
	`java-library`
	`maven-publish`
}

group = providers.gradleProperty("maven_group").get()
version = providers.gradleProperty("lib_version").get()

repositories {
	mavenCentral()
}

dependencies {
	testImplementation(platform("org.junit:junit-bom:5.11.4"))
	testImplementation("org.junit.jupiter:junit-jupiter")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
	testImplementation("com.github.luben:zstd-jni:1.5.7-28")
}

java {
	withSourcesJar()
}

val hasJava22 = JavaVersion.current().majorVersion.toInt() >= 22

val java22SourceSet = sourceSets.create("java22") {
	java.srcDir("src/main/java22")
	compileClasspath += sourceSets.main.get().output
}

tasks.withType<JavaCompile>().configureEach {
	options.encoding = "UTF-8"
	if (name == "compileJava22Java") {
		enabled = hasJava22
		if (hasJava22) {
			options.release.set(22)
		}
	} else {
		options.release.set(17)
	}
}

tasks.withType<Test>().configureEach {
	useJUnitPlatform()
	if (JavaVersion.current().majorVersion.toInt() >= 24) {
		jvmArgs("--sun-misc-unsafe-memory-access=deny")
	}
}

val testNative = tasks.register<Test>("testNative") {
	enabled = hasJava22
	dependsOn(tasks.named("jar"))
	description = "Runs the test suite against the Multi-Release JAR (Java 22+ FFM libzstd path)."
	group = LifecycleBasePlugin.VERIFICATION_GROUP
	testClassesDirs = sourceSets.test.get().output.classesDirs
	classpath = files(tasks.named<Jar>("jar").flatMap { it.archiveFile }) +
		sourceSets.test.get().output +
		configurations.testRuntimeClasspath.get()
	if (hasJava22) {
		jvmArgs("--enable-native-access=ALL-UNNAMED")
	}
}

tasks.named("check") {
	dependsOn(testNative)
}

val licenseFiles = copySpec {
	into("META-INF/licenses/aircompressor") {
		from("license.txt") { rename { "LICENSE.txt" } }
		from("notice.md") { rename { "NOTICE.txt" } }
		from("UPSTREAM.md")
	}
}

tasks.named<Jar>("jar") {
	if (hasJava22) {
		dependsOn(tasks.named("compileJava22Java"))
		into("META-INF/versions/22") {
			from(java22SourceSet.output)
		}
	}
	with(licenseFiles)
	manifest {
		attributes(
			"Multi-Release" to "true",
			"Implementation-Title" to "aircompressor (zstd only, pure Java + optional Java 22+ FFM libzstd)",
			"Implementation-Version" to project.version.toString(),
			"Implementation-Vendor" to "Skidamek fork of airlift/aircompressor 2.0.3",
			"X-License" to "Apache-2.0",
		)
	}
}

tasks.named<Jar>("sourcesJar") {
	with(licenseFiles)
}

publishing {
	publications {
		create<MavenPublication>("mavenJava") {
			artifactId = rootProject.name
			from(components["java"])
			pom {
				name.set(artifactId)
				description.set("Pure-Java, Unsafe-free zstd-only fork of airlift/aircompressor 2.0.3 with raw-content prefix support.")
				url.set("https://github.com/Skidamek/aircompressor")
				licenses {
					license {
						name.set("Apache-2.0")
						url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
					}
				}
				scm {
					url.set("https://github.com/Skidamek/aircompressor")
					connection.set("scm:git:https://github.com/Skidamek/aircompressor.git")
					developerConnection.set("scm:git:ssh://git@github.com:Skidamek/aircompressor.git")
				}
			}
		}
	}
	repositories {
		maven {
			name = "mavenRepo"
			url =
				providers
					.gradleProperty("mavenRepoDir")
					.map { rootProject.file(it).toURI() }
					.orElse(
						rootProject.layout.buildDirectory
							.dir("maven-repo")
							.map { it.asFile.toURI() },
					).get()
		}
	}
}
