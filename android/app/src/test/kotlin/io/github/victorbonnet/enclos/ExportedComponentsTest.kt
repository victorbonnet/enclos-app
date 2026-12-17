package io.github.victorbonnet.enclos

import android.content.ComponentName
import android.content.IntentFilter
import android.content.pm.ComponentInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * Every service, receiver and provider another app may reach, in the debug build's merged manifest (the app's
 * own, the debug source set's and every library's), is listed here with the permission that gates its callers
 * and the intent filters it answers. A library update or a manifest edit that exports one more, drops a
 * permission or widens a filter fails this test until the list below is changed on purpose and reviewed.
 *
 * It reads the package as Robolectric parsed it from the merged manifest (`PackageManager`), not the source
 * manifests. Activities are `ExportedActivitiesTest`'s.
 */
@RunWith(RobolectricTestRunner::class)
class ExportedComponentsTest {

    /** What another app sees of an exported component: who may call it, and what it answers. */
    private data class Export(val permission: String?, val filters: Set<String>)

    private val expectedReceivers = mapOf(
        // Firebase messaging (docs/adr/0010): only Google Play services holds SEND, so only it delivers pushes.
        "com.google.firebase.iid.FirebaseInstanceIdReceiver" to Export(
            permission = "com.google.android.c2dm.permission.SEND",
            filters = setOf(filter("com.google.android.c2dm.intent.RECEIVE")),
        ),
        // AndroidX profile installer: DUMP is held by the shell (adb) and the system, which install and
        // benchmark baseline profiles; no app may hold it.
        "androidx.profileinstaller.ProfileInstallReceiver" to Export(
            permission = "android.permission.DUMP",
            filters = setOf(
                filter("androidx.profileinstaller.action.INSTALL_PROFILE"),
                filter("androidx.profileinstaller.action.SKIP_FILE"),
                filter("androidx.profileinstaller.action.SAVE_PROFILE"),
                filter("androidx.profileinstaller.action.BENCHMARK_OPERATION"),
            ),
        ),
    )
    private val expectedServices = emptyMap<String, Export>()
    private val expectedProviders = emptyMap<String, Export>()

    private val context = RuntimeEnvironment.getApplication()
    private val pm = context.packageManager
    private val pkg: PackageInfo = pm.getPackageInfo(
        context.packageName,
        PackageManager.PackageInfoFlags.of(
            (PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or
                PackageManager.GET_PROVIDERS or PackageManager.GET_META_DATA or
                // A component disabled in the manifest can be enabled at run time: count it too.
                PackageManager.MATCH_DISABLED_COMPONENTS).toLong(),
        ),
    )

    @Test
    fun readsTheMergedDebugManifest() {
        // Guards against passing on an empty or wrong manifest: the app's, the debug source set's and a
        // library's components are all there.
        val activities = pkg.activities.orEmpty().map { it.name }
        assertTrue(activities.toString(), "io.github.victorbonnet.enclos.MainActivity" in activities)
        assertTrue(activities.toString(), "io.github.victorbonnet.enclos.AgentListProbeActivity" in activities)
        val services = pkg.services.orEmpty().map { it.name }
        assertTrue(services.toString(), "io.github.victorbonnet.enclos.PushService" in services)
        assertTrue(services.toString(), "com.google.firebase.messaging.FirebaseMessagingService" in services)
        val receivers = pkg.receivers.orEmpty().map { it.name }
        assertTrue(receivers.toString(), "com.google.firebase.iid.FirebaseInstanceIdReceiver" in receivers)
        val providers = pkg.providers.orEmpty().map { it.name }
        assertTrue(providers.toString(), "androidx.core.content.FileProvider" in providers)
    }

    @Test
    fun exportedReceiversAreTheListedOnes() {
        val actual = pkg.receivers.orEmpty().filter { it.exported }.associate {
            it.name to Export(it.permission, filters(shadowOf(pm).getIntentFiltersForReceiver(it.component())))
        }
        assertEquals(expectedReceivers, actual)
    }

    @Test
    fun noServiceIsExported() {
        val actual = pkg.services.orEmpty().filter { it.exported }.associate {
            it.name to Export(it.permission, filters(shadowOf(pm).getIntentFiltersForService(it.component())))
        }
        assertEquals(expectedServices, actual)
    }

    @Test
    fun noProviderIsExported() {
        val actual = pkg.providers.orEmpty().filter { it.exported }.associate {
            it.name to Export(
                "read=${it.readPermission} write=${it.writePermission} authority=${it.authority}",
                emptySet(),
            )
        }
        assertEquals(expectedProviders, actual)
    }

    @Test
    fun everyExportedComponentIsPermissionGated() {
        // Redundant with the lists, and kept so a future entry without a permission reads as what it is.
        for (receiver in pkg.receivers.orEmpty().filter { it.exported }) {
            assertNotNull("${receiver.name} is exported without a permission", receiver.permission)
        }
        for (service in pkg.services.orEmpty().filter { it.exported }) {
            assertNotNull("${service.name} is exported without a permission", service.permission)
        }
    }

    @Test
    fun privateComponentsKeepTheirIntegration() {
        // The app's file sharing: private, reached only through the one-file grants it hands out.
        val files = pkg.providers.orEmpty().single { it.name == "androidx.core.content.FileProvider" }
        assertFalse(files.exported)
        assertTrue(files.grantUriPermissions)
        assertEquals("io.github.victorbonnet.enclos.files", files.authority)

        // Firebase starts only from EnclosApp, never from its own provider.
        assertTrue(pkg.providers.orEmpty().none { it.name == "com.google.firebase.provider.FirebaseInitProvider" })

        // Pushes reach the app's own service from Firebase in the app's process, not from other apps.
        val push = pkg.services.orEmpty().single { it.name == "io.github.victorbonnet.enclos.PushService" }
        assertFalse(push.exported)
        assertEquals(
            setOf(filter("com.google.firebase.MESSAGING_EVENT")),
            filters(shadowOf(pm).getIntentFiltersForService(push.component())),
        )

        // JobScheduler binds to it only when the caller holds BIND_JOB_SERVICE (the system).
        val jobs = pkg.services.orEmpty().single {
            it.name == "com.google.android.datatransport.runtime.scheduling.jobscheduling.JobInfoSchedulerService"
        }
        assertFalse(jobs.exported)
        assertEquals("android.permission.BIND_JOB_SERVICE", jobs.permission)
    }

    private fun ComponentInfo.component() = ComponentName(packageName, name)

    private fun filters(list: List<IntentFilter>): Set<String> = list.map { f ->
        signature(
            actions = (0 until f.countActions()).map { f.getAction(it) },
            categories = (0 until f.countCategories()).map { f.getCategory(it) },
            schemes = (0 until f.countDataSchemes()).map { f.getDataScheme(it) },
            authorities = (0 until f.countDataAuthorities()).map { i ->
                val authority = f.getDataAuthority(i)
                "${authority.host}:${authority.port}"
            },
            paths = (0 until f.countDataPaths()).map { i ->
                val path = f.getDataPath(i)
                "${path.path}:${path.type}"
            },
            schemeSpecificParts = (0 until f.countDataSchemeSpecificParts()).map { i ->
                val part = f.getDataSchemeSpecificPart(i)
                "${part.path}:${part.type}"
            },
            types = (0 until f.countDataTypes()).map { f.getDataType(it) },
            uriRelativeFilterGroups = (0 until f.countUriRelativeFilterGroups()).map { i ->
                val group = f.getUriRelativeFilterGroup(i)
                "action=${group.action} filters=${group.uriRelativeFilters.map { filter ->
                    "${filter.uriPart}:${filter.patternType}:${filter.filter}"
                }.sorted()}"
            },
            priority = f.priority,
        )
    }.toSet()

    private fun filter(vararg actions: String) = signature(
        actions = actions.toList(),
        categories = emptyList(),
        schemes = emptyList(),
        authorities = emptyList(),
        paths = emptyList(),
        schemeSpecificParts = emptyList(),
        types = emptyList(),
        uriRelativeFilterGroups = emptyList(),
        priority = 0,
    )

    private fun signature(
        actions: List<String>,
        categories: List<String>,
        schemes: List<String>,
        authorities: List<String>,
        paths: List<String>,
        schemeSpecificParts: List<String>,
        types: List<String>,
        uriRelativeFilterGroups: List<String>,
        priority: Int,
    ) = "actions=${actions.sorted()} categories=${categories.sorted()} schemes=${schemes.sorted()} " +
        "authorities=${authorities.sorted()} paths=${paths.sorted()} schemeSpecificParts=${schemeSpecificParts.sorted()} " +
        "types=${types.sorted()} uriRelativeFilterGroups=${uriRelativeFilterGroups.sorted()} priority=$priority"
}
