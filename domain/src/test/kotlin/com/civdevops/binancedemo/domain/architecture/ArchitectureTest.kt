package com.civdevops.binancedemo.domain.architecture

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Checks the module boundaries (what each module is allowed to import). Violations are collected
 * into a list and compared to an empty list, so the failure message shows every bad file at once.
 */
class ArchitectureTest {

    private val domainFiles: List<KoFileDeclaration> = Konsist.scopeFromProduction(moduleName = "domain").files

    private val forbiddenInDomain = listOf(
        "android.",
        "androidx.",
        "dagger.",
        "javax.inject.",
        "okhttp3.",
        "retrofit2.",
        "com.google.firebase.",
        "kotlinx.serialization.",
        "java.",
    )

    private val moneyPackage = "com.civdevops.binancedemo.domain.money"

    @Test
    fun theScopeActuallyContainsTheDomainSources() {
        // Make sure Konsist actually found files, otherwise the test would pass with nothing
        // checked.
        assertTrue("domain scope has ${domainFiles.size} files", domainFiles.size >= 10)
        assertTrue(domainFiles.any { it.name == "TradingEngine" })
    }

    @Test
    fun domain_importsNoPlatformOrFrameworkPackages_exceptJavaMathInMoney() {
        val violations = domainFiles.flatMap { file ->
            file.imports
                .map { it.name }
                .filter { name -> forbiddenInDomain.any { name.startsWith(it) } && !isAllowed(file, name) }
                .map { name -> "${file.path}: import $name" }
        }
        assertEquals(emptyList<String>(), violations)
    }

    @Test
    fun domain_codeUsesNoFullyQualifiedJavaApis_outsideMoney() {
        val fullyQualifiedJava = Regex("""\bjava\.[a-z]+\.""")
        val violations = domainFiles
            .filter { it.packagee?.name != moneyPackage }
            .filter { file -> fullyQualifiedJava.containsMatchIn(file.text.withoutImportsAndComments()) }
            .map { it.path }
        assertEquals(emptyList<String>(), violations)
    }

    @Test
    fun domain_hasNoDependencyInjectionAnnotations() {
        val violations = domainFiles.flatMap { file ->
            file.classes().filter { klass ->
                klass.annotations.any { it.name in DI_ANNOTATIONS }
            }.map { "${file.path}: ${it.name}" }
        }
        assertEquals(emptyList<String>(), violations)
    }

    @Test
    fun okHttp_isOnlyUsedInTheBinanceOkHttpAdapterPackage() {
        val violations = Konsist.scopeFromProject().files
            .filter { file -> file.imports.any { it.name.startsWith("okhttp3.") } }
            .filterNot { it.packagee?.name?.startsWith("com.civdevops.binancedemo.data.binance.okhttp") == true }
            .map { it.path }
        assertEquals(emptyList<String>(), violations)
    }

    @Test
    fun retrofit_isOnlyUsedInTheBinanceNetworkAdapterPackage() {
        val violations = Konsist.scopeFromProject().files
            .filter { file -> file.imports.any { it.name.startsWith("retrofit2.") } }
            .filterNot { it.packagee?.name?.startsWith("com.civdevops.binancedemo.data.binance.okhttp") == true }
            .map { it.path }
        assertEquals(emptyList<String>(), violations)
    }

    private fun isAllowed(file: KoFileDeclaration, import: String): Boolean =
        import.startsWith("java.math.") && file.packagee?.name == moneyPackage

    private fun String.withoutImportsAndComments(): String = lines()
        .filterNot { it.trimStart().startsWith("import ") }
        .joinToString("\n")
        .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
        .replace(Regex("""//.*"""), "")

    private companion object {
        val DI_ANNOTATIONS = setOf("Inject", "Singleton", "Module", "Provides", "Binds", "InstallIn", "HiltViewModel")
    }
}
