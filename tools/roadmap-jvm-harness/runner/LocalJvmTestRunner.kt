package local.meshnet.test

import org.junit.Test
import java.lang.reflect.InvocationTargetException

fun main(args: Array<String>) {
    var passed = 0
    var failed = 0
    val failures = mutableListOf<String>()
    for (className in args.distinct().sorted()) {
        val klass = try { Class.forName(className) } catch (error: Throwable) {
            failed++; failures += "$className: class load failed: ${error.message}"; continue
        }
        val tests = klass.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }.sortedBy { it.name }
        for (method in tests) {
            try {
                val instance = klass.getDeclaredConstructor().newInstance()
                method.invoke(instance)
                passed++
            } catch (error: InvocationTargetException) {
                failed++
                failures += "$className.${method.name}: ${error.targetException::class.java.simpleName}: ${error.targetException.message}"
            } catch (error: Throwable) {
                failed++
                failures += "$className.${method.name}: ${error::class.java.simpleName}: ${error.message}"
            }
        }
    }
    println("Pure JVM roadmap tests: $passed passed, $failed failed")
    failures.forEach { println("FAIL: $it") }
    if (failed > 0) error("Roadmap JVM tests failed")
}
