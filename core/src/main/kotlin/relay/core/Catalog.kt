package relay.core

import java.util.Locale

data class RemoteFile(val id: Int, val name: String, val size: Long, val scope: String, val messageId: Long = 0L)

/** ZIP_DISKS uses native .z01/.z02/.../.zip offsets, not ordinary binary splitting. */
enum class ArchiveKind { RAR, RAR_BINARY, SEVEN_Z, ZIP, ZIP_DISKS, TAR }

data class MediaEntry(val name: String, val files: List<RemoteFile>, val issue: String? = null,
    val multipart: Boolean = false, val archive: ArchiveKind? = null) {
    val size get() = files.fold(0L) { total, f -> Math.addExact(total, f.size) }
    fun map(): PieceMap {
        require(issue == null) { issue ?: "Invalid entry" }
        require(archive == null) { "Archive headers must be resolved first" }
        return PieceMap(files.map { Piece(it.id, it.size) })
    }
}

object Catalog {
    private val extensions = setOf("mkv", "mp4", "m4v", "webm", "avi", "mov", "ts", "m2ts", "mpg", "mpeg", "mp3", "flac", "ogg", "opus", "wav", "m4a")
    private val videoExtensions = extensions - setOf("mp3","flac","ogg","opus","wav","m4a")
    private val split = Regex("^(.+)\\.(\\d{3,5})$")
    private val rarParts = Regex("^(.+)\\.part(\\d{1,5})\\.rar$",RegexOption.IGNORE_CASE)
    private val rarOld = Regex("^(.+)\\.r([0-9]{2})$",RegexOption.IGNORE_CASE)
    private val zipDisks = Regex("^(.+)\\.z([0-9]{2,5})$",RegexOption.IGNORE_CASE)
    internal fun media(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in extensions
    internal fun video(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in videoExtensions
    private fun archive(name: String) = when(name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "rar" -> ArchiveKind.RAR
        "7z" -> ArchiveKind.SEVEN_Z
        "zip" -> ArchiveKind.ZIP
        "tar" -> ArchiveKind.TAR
        else -> null
    }
    private data class Group(val scope: String,val base: String,val kind: String,val archive: ArchiveKind?)
    fun group(input: Collection<RemoteFile>): List<MediaEntry> {
        val files = input.distinctBy { Triple(it.scope,it.id,it.name) }.filter { it.size > 0 }
        val oldRarBases = files.mapNotNull { f -> rarOld.matchEntire(f.name)?.let { f.scope to it.groupValues[1].lowercase(Locale.ROOT) } }.toSet()
        val zipBases = files.mapNotNull { f -> zipDisks.matchEntire(f.name)?.let { f.scope to it.groupValues[1].lowercase(Locale.ROOT) } }.toSet()
        val groups = linkedMapOf<Group,MutableList<Pair<Int,RemoteFile>>>()
        val output = mutableListOf<MediaEntry>()
        fun add(base: String,kind: String,archive: ArchiveKind?,index: Int,f: RemoteFile) {
            groups.getOrPut(Group(f.scope,base,kind,archive)) { mutableListOf() }.add(index to f)
        }
        for(f in files) {
            val lower = f.name.lowercase(Locale.ROOT)
            val rarPart = rarParts.matchEntire(f.name)
            val old = rarOld.matchEntire(f.name)
            val zd = zipDisks.matchEntire(f.name)
            val numbered = split.matchEntire(f.name)
            when {
                rarPart != null -> add(rarPart.groupValues[1]+".rar","rar-part",ArchiveKind.RAR,rarPart.groupValues[2].toInt(),f)
                old != null -> add(old.groupValues[1].lowercase(Locale.ROOT)+".rar","rar-old",ArchiveKind.RAR,old.groupValues[2].toInt()+2,f)
                lower.endsWith(".rar") && (f.scope to lower.removeSuffix(".rar")) in oldRarBases ->
                    add(lower,"rar-old",ArchiveKind.RAR,1,f)
                zd != null -> add(zd.groupValues[1].lowercase(Locale.ROOT)+".zip","zip-disk",ArchiveKind.ZIP_DISKS,zd.groupValues[2].toInt(),f)
                lower.endsWith(".zip") && (f.scope to lower.removeSuffix(".zip")) in zipBases ->
                    add(lower,"zip-disk",ArchiveKind.ZIP_DISKS,Int.MAX_VALUE,f)
                numbered != null && (media(numbered.groupValues[1]) || archive(numbered.groupValues[1]) != null) ->
                    add(numbered.groupValues[1],"binary",archive(numbered.groupValues[1])?.let { if(it == ArchiveKind.RAR) ArchiveKind.RAR_BINARY else it },numbered.groupValues[2].toInt(),f)
                media(f.name) -> output.add(MediaEntry(f.name,listOf(f)))
                archive(f.name) != null -> output.add(MediaEntry(f.name,listOf(f),archive=archive(f.name)))
            }
        }
        for((group,parts) in groups) {
            val sorted = parts.sortedBy { it.first }
            val numbered = if(group.kind == "zip-disk") sorted.filter { it.first != Int.MAX_VALUE } else sorted
            val issue = when {
                group.archive != null && sorted.size > 64 -> "Too many numbered parts (maximum 64)"
                numbered.withIndex().any { (i,p) -> p.first != i+1 } -> "Missing or duplicate numbered parts"
                group.kind == "zip-disk" && sorted.count { it.first == Int.MAX_VALUE } != 1 -> "Missing or duplicate final ZIP volume"
                group.kind == "binary" && group.archive == null && sorted.size < 2 -> "Only one numbered part found; scan more messages"
                else -> null
            }
            val display = when(group.kind) {
                "rar-old" -> sorted.first().second.name.substringBeforeLast('.')+".rar"
                "zip-disk" -> sorted.last().second.name.substringBeforeLast('.')+".zip"
                else -> group.base
            }
            output.add(MediaEntry(display,sorted.map { it.second },issue,sorted.size > 1 || group.kind != "binary" || group.archive == null,group.archive))
        }
        return output.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }
}
