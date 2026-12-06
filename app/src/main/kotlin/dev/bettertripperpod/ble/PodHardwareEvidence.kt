package dev.bettertripperpod.ble

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import dev.bettertripperpod.core.model.Maneuver
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

/** Rider-confirmed day-mode samples and opt-ins for one remembered Pod on this Android build. */
internal object PodHardwareEvidence {
    private var cachedFile: File? = null
    private var cachedRecord: PodHardwareRecord? = null

    @Synchronized
    fun recordSample(context: Context, peer: String, maneuver: Maneuver): Boolean {
        val selected = PodCompanionAssociation.from(peer, id = null) ?: return false
        val previous = current(context)
        val unchangedPeer = previous?.peer == selected.address
        val record = previous?.takeIf { unchangedPeer } ?: PodHardwareRecord(selected.address)
        val updated = record.copy(maneuvers = record.maneuvers or maneuver.evidenceBit())
        if (save(context, updated)) return true
        if (previous != null && !unchangedPeer) clear(context)
        return false
    }

    @Synchronized
    fun verifiedPeer(context: Context): String? = current(context)?.peer

    @Synchronized
    fun allows(context: Context, peer: String, maneuver: Maneuver): Boolean {
        val selected = PodCompanionAssociation.from(peer, id = null) ?: return false
        val record = current(context) ?: return false
        return selected.address == record.peer && (record.maneuvers and maneuver.evidenceBit()) != 0L
    }

    @Synchronized
    fun foregroundEnabled(context: Context): Boolean = current(context)?.foreground == true

    @Synchronized
    fun setForeground(context: Context, enabled: Boolean): Boolean {
        val record = current(context) ?: return !enabled
        if (record.foreground == enabled) return true
        if (save(context, record.copy(foreground = enabled))) return true
        if (!enabled) clear(context)
        return false
    }

    @Synchronized
    fun presence(context: Context): PodCompanionAssociation? = current(context)?.presence

    @Synchronized
    fun armPresence(context: Context, association: PodCompanionAssociation): Boolean {
        val record = current(context) ?: return false
        if (record.peer != association.address || (Build.VERSION.SDK_INT >= 33) != (association.id != null)) return false
        return record.presence == association || save(context, record.copy(presence = association))
    }

    /** Remove local eligibility before returning the exact association for Android unregistration. */
    @Synchronized
    fun disarmPresence(context: Context): PodCompanionAssociation? {
        val record = current(context) ?: return null
        val association = record.presence ?: return null
        if (!save(context, record.copy(presence = null))) clear(context)
        return association
    }

    @Synchronized
    fun clear(context: Context) {
        val file = file(context)
        cachedFile = file.baseFile
        cachedRecord = null
        runCatching { file.delete() }
    }

    private fun current(context: Context): PodHardwareRecord? {
        val file = file(context)
        if (cachedFile != file.baseFile) {
            cachedFile = file.baseFile
            cachedRecord = read(file)
            if (cachedRecord == null) runCatching { file.delete() }
        }
        return cachedRecord
    }

    private fun save(context: Context, record: PodHardwareRecord): Boolean {
        val file = file(context)
        val output = try {
            file.startWrite()
        } catch (_: IOException) {
            return false
        } catch (_: SecurityException) {
            return false
        }
        try {
            val data = DataOutputStream(output)
            record.write(data, Build.FINGERPRINT, Build.VERSION.SDK_INT)
            data.flush()
            file.finishWrite(output)
        } catch (_: IOException) {
            file.failWrite(output)
            return false
        } catch (_: SecurityException) {
            file.failWrite(output)
            return false
        }
        val written = read(file)
        cachedFile = file.baseFile
        cachedRecord = written
        return written == record
    }

    private fun read(file: AtomicFile): PodHardwareRecord? = try {
        file.openRead().use { input ->
            if (input.channel.size() > MAX_RECORD_BYTES) return null
            PodHardwareRecord.read(DataInputStream(input), Build.FINGERPRINT, Build.VERSION.SDK_INT)
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    private fun file(context: Context): AtomicFile = AtomicFile(File(context.noBackupFilesDir, "pod-hardware-evidence"))

    private const val MAX_RECORD_BYTES = 4_096L
}

internal data class PodHardwareRecord(
    val peer: String,
    val maneuvers: Long = 0,
    val foreground: Boolean = false,
    val presence: PodCompanionAssociation? = null,
) {
    override fun toString(): String = "PodHardwareRecord"

    fun write(output: DataOutputStream, build: String, sdk: Int) {
        output.writeInt(VERSION)
        output.writeUTF(build)
        output.writeInt(sdk)
        output.writeUTF(peer)
        output.writeLong(maneuvers)
        output.writeBoolean(foreground)
        output.writeBoolean(presence != null)
        presence?.let { output.writeInt(it.id ?: 0) }
    }

    companion object {
        private const val VERSION = 2
        private val knownMask = (1L shl Maneuver.entries.size) - 1

        fun read(input: DataInputStream, build: String, sdk: Int): PodHardwareRecord? {
            val version = input.readInt()
            if (version !in 1..VERSION || input.readUTF() != build || input.readInt() != sdk) return null
            val peer = PodCompanionAssociation.from(input.readUTF(), id = null)?.address ?: return null
            val mask = if (version == 1) input.readInt().toLong() else input.readLong()
            if (mask <= 0 || (mask and (if (version == 1) 15L else knownMask).inv()) != 0L) return null
            val foreground = input.readBoolean()
            val presence = if (input.readBoolean()) {
                val id = input.readInt()
                if ((sdk >= 33 && id <= 0) || (sdk < 33 && id != 0)) return null
                PodCompanionAssociation.from(peer, id.takeIf { it > 0 }) ?: return null
            } else {
                null
            }
            if (input.read() != -1) return null
            return PodHardwareRecord(peer, mask, foreground, presence)
        }
    }
}

// Append-only Maneuver order preserves the four version-1 evidence bits.
internal fun Maneuver.evidenceBit(): Long = 1L shl ordinal
