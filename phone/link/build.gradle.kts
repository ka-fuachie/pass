import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { alias(libs.plugins.kotlin.jvm) }

// No Android in here, so it can be tested on any computer, and against the Mac app.
kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

dependencies {
    api(libs.serialization.json)
    testImplementation(libs.junit)
}

// What check/ runs. They use the same code as the app.
for ((name, main) in mapOf("both" to "pass.link.BothKt", "phone" to "pass.link.PhoneKt", "mac" to "pass.link.MacKt")) {
    val set = sourceSets.create(name) {
        kotlin.srcDir("../../check/$name")
        compileClasspath += sourceSets["main"].output + configurations["runtimeClasspath"]
        runtimeClasspath += output + compileClasspath
    }
    kotlin.target.compilations.getByName(name).associateWith(kotlin.target.compilations.getByName("main"))
    tasks.register<JavaExec>(name) {
        classpath = set.runtimeClasspath
        mainClass = main
        workingDir = rootDir.parentFile
    }
}
