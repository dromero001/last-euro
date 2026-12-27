plugins {
    id("java-module")
}

// The rules. They depend on nothing: not on HTTP, SQL, Redis or Spring.
tasks.compileJava {
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}
