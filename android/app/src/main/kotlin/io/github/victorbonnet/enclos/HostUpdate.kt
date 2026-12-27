package io.github.victorbonnet.enclos

/** The track an Enclos host takes its own updates from. */
enum class UpdateTrack(val label: String) { Release("Release"), Dev("Dev") }

/** The Enclos build a host reported as installed, on its [track]. */
data class InstalledBuild(val track: UpdateTrack, val version: String, val build: Long) {
    /** "Release 1.4.2 · build 142" */
    val line: String
        get() = "${track.label} $version · build $build"
}

/** Whether a sandbox's proxy came back after the host restored itself. */
enum class ProxyRecovery { RunningAgain, RemainsStopped }

/**
 * What the host knows of a sandbox's runtime after it restored itself. Only an
 * unverified runtime has approved wording, so a verified outcome cannot be
 * modelled yet.
 */
enum class RuntimeRecovery { Unverified }

/** One sandbox's services as the host reported them after restoring itself. */
data class RestoredService(val name: String, val proxy: ProxyRecovery, val runtime: RuntimeRecovery) {
    /** "research · Proxy running again. Runtime status unverified." */
    val line: String
        get() {
            val proxyLine = when (proxy) {
                ProxyRecovery.RunningAgain -> "Proxy running again."
                ProxyRecovery.RemainsStopped -> "Proxy remains stopped."
            }
            val runtimeLine = when (runtime) {
                RuntimeRecovery.Unverified -> "Runtime status unverified."
            }
            return "$name · $proxyLine $runtimeLine"
        }
}

/**
 * What the host reported for a failed host-wide Enclos update whose restoration
 * it confirmed; the app keeps it across its own restart. Nothing in the app
 * builds it yet: the app has no host-update record, so the screen is
 * unreachable until one exists.
 */
data class RestoredUpdate(val installed: InstalledBuild, val services: List<RestoredService>)

/**
 * What the host update screen shows. Only this one state has approved copy;
 * other host-update states have no approved design and are not implemented here.
 */
sealed interface HostUpdateState {
    /**
     * [update] as [host] reported it: a failed host-wide Enclos update whose
     * restoration the host confirmed, kept by the app across its own restart.
     * Nothing in the app builds it yet: the app has no host-update record, so
     * the screen is unreachable until one exists.
     */
    data class Restored(val host: String, val update: RestoredUpdate) : HostUpdateState
}
