import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.getByType

/** Name of the version catalog shared by the build and the convention plugins. */
private const val CATALOG_NAME = "libs"

/** The shared version catalog, for convention plugins that cannot use the generated `libs` accessor. */
internal val Project.catalog: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named(CATALOG_NAME)

/** Returns the library declared under [alias] in the shared version catalog. */
internal fun VersionCatalog.library(alias: String): Provider<MinimalExternalModuleDependency> =
    findLibrary(alias).orElseThrow { IllegalStateException("No library '$alias' in the version catalog") }

/** Returns the version declared under [alias] in the shared version catalog. */
internal fun VersionCatalog.version(alias: String): String =
    findVersion(alias).orElseThrow { IllegalStateException("No version '$alias' in the version catalog") }.requiredVersion
