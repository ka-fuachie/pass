import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { alias(libs.plugins.kotlin.jvm) }

// No Android in here, so it can be tested on any computer, and against the Mac app.
kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

dependencies {
    api(libs.serialization.json)
    testImplementation(libs.junit)
}

// check/both.sh
val both = sourceSets.create("both") {
    kotlin.srcDir("../../check")
    compileClasspath += sourceSets["main"].output + configurations["runtimeClasspath"]
    runtimeClasspath += output + compileClasspath
}
kotlin.target.compilations.getByName("both").associateWith(kotlin.target.compilations.getByName("main"))
tasks.register<JavaExec>("both") {
    classpath = both.runtimeClasspath
    mainClass = "pass.link.BothKt"
}
