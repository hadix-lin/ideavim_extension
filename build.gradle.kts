plugins {
	id("org.jetbrains.intellij.platform")
	kotlin("jvm") version "2.4.21"
}

intellijPlatform {
	pluginConfiguration.ideaVersion.sinceBuild = "263"
}

kotlin{
	jvmToolchain(25)
}

dependencies {
	compileOnly(kotlin("stdlib"))
	testImplementation(kotlin("test"))
	intellijPlatform {
		intellijIdea("2026.3")
		plugin("IdeaVim:2.49.1")
		bundledPlugin("com.intellij.modules.jna")
	}
}

group = "io.github.hadix"
version = "1.10.0"

repositories {
	mavenCentral()

	intellijPlatform {
		defaultRepositories()
	}
}