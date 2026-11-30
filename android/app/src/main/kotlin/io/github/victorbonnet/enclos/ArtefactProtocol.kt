package io.github.victorbonnet.enclos

import org.json.JSONObject
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64

internal const val ARTEFACTS_CAPABILITY = "artefacts"
private const val MAX_FILES = 256
private const val MAX_LIST_BYTES = 1L shl 30
private const val MAX_PART_BYTES = 45_000
private val artefactId = Regex("[A-Za-z0-9_-]{22}")
private val mediaType = Regex("[A-Za-z0-9!#$&^_.+-]{1,64}/[A-Za-z0-9!#$&^_.+-]{1,64}")
private val base64url = Regex("[A-Za-z0-9_-]*")

internal fun offersSandboxArtefacts(capabilities: Set<String>, hasListedAgent: Boolean) =
    ARTEFACTS_CAPABILITY in capabilities && hasListedAgent

internal fun validArtefactName(name: String): Boolean =
    name.isNotEmpty() && !name.startsWith('.') && '/' !in name &&
        name.codePointCount(0, name.length) <= 120 && Charsets.UTF_8.newEncoder().canEncode(name) &&
        !Visible.hasHidden(name)

internal fun artefactLinkName(destination: String): String? {
    if (!destination.substringBefore(':').equals("enclos-artefact", ignoreCase = true)) return null
    return destination.substringAfter(':', "").takeIf {
        validArtefactName(it) && it.none { character -> character in "?>#\\" }
    }
}

internal data class PublishedArtefact(val attachment: Attachment, val arrived: Long) {
    val id get() = attachment.id
    val name get() = attachment.name
}

internal class ArtefactListing(private val sandbox: String) {
    var count: Int? = null
        private set
    var files: List<PublishedArtefact> = emptyList()
        private set
    val complete get() = files.size == count

    fun append(frame: JSONObject) {
        require(!complete && frame.opt("sandbox") == sandbox)
        val total = frame.integer("count")
        require(total in 0L..MAX_FILES.toLong() && (count == null || count?.toLong() == total))
        val entries = requireNotNull(frame.optJSONArray("files"))
        require(entries.length() <= total - files.size && (total == 0L || entries.length() > 0))
        val next = files + List(entries.length()) { index ->
            val entry = requireNotNull(entries.optJSONObject(index))
            val id = entry.string("id")
            val name = entry.string("name")
            val mime = entry.string("mime")
            val size = entry.integer("size")
            val arrived = entry.integer("arrived")
            require(artefactId.matches(id) && validArtefactName(name) && mediaType.matches(mime))
            require(size in 0L..Attachments.MOST_SIZE)
            // A valid Unix timestamp must also fit the app's date formatter.
            require(arrived in -62_135_596_800L..253_402_300_799L)
            PublishedArtefact(Attachment(id, mime, name, size), arrived)
        }
        require(next.zipWithNext().all { (earlier, later) -> earlier.arrived >= later.arrived })
        require(next.distinctBy { it.id }.size == next.size && next.distinctBy { it.name }.size == next.size)
        require(next.sumOf { it.attachment.size } <= MAX_LIST_BYTES)
        count = total.toInt()
        files = next
    }
}

/** A single bridge copy, written into private staging storage until the last part verifies. */
internal class ArtefactTransfer(private val id: String, private val size: Long, private val output: OutputStream) {
    init {
        require(artefactId.matches(id) && size in 0L..Attachments.MOST_SIZE)
    }

    private val digest = MessageDigest.getInstance("SHA-256")
    private var expectedHash: ByteArray? = null
    var offset = 0L
        private set
    var complete = false
        private set

    fun append(frame: JSONObject) {
        require(!complete && frame.opt("artefact") == id)
        require(frame.integer("offset") == offset && frame.integer("size") == size)
        val hash = decode(frame.string("sha256"), 32)
        require(hash.size == 32 && expectedHash?.contentEquals(hash) != false)
        val bytes = decode(frame.string("data"), MAX_PART_BYTES)
        require(bytes.size <= size - offset && (bytes.isNotEmpty() || size == 0L))
        digest.update(bytes)
        val last = offset + bytes.size == size
        if (last) require(MessageDigest.isEqual(hash, digest.digest()))
        output.write(bytes)
        expectedHash = hash
        offset += bytes.size
        complete = last
    }

    private fun decode(value: String, max: Int): ByteArray {
        require(value.length <= (max * 4 + 2) / 3 && base64url.matches(value))
        return Base64.getUrlDecoder().decode(value).also { require(it.size <= max) }
    }
}

private fun JSONObject.string(key: String): String = requireNotNull(opt(key) as? String)

private fun JSONObject.integer(key: String): Long {
    val value = opt(key)
    require(value is Int || value is Long)
    return (value as Number).toLong()
}
