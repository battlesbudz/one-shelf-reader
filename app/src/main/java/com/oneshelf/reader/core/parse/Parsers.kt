package com.oneshelf.reader.core.parse

import com.oneshelf.reader.core.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import java.io.StringReader

data class ParsedEpub(val title:String,val author:String,val chapters:List<Chapter>,val cover:ByteArray?)
object EpubParser {
 fun parse(bytes:ByteArray):ParsedEpub {
  val entries=linkedMapOf<String,ByteArray>();ZipInputStream(bytes.inputStream()).use{z->while(true){val e=z.nextEntry?:break;if(!e.isDirectory)entries[e.name]=z.readBytes()}}
  val container=entries["META-INF/container.xml"]?.decodeToString()?:error("Missing container.xml");val opfPath=Regex("full-path=[\"']([^\"']+)").find(container)?.groupValues?.get(1)?:error("Missing package path");val opf=doc(entries[opfPath]?.decodeToString()?:error("Missing package document"));val title=text(opf,"//*[local-name()='title']").ifEmpty{"Untitled"};val author=text(opf,"//*[local-name()='creator']");val base=opfPath.substringBeforeLast('/',"");val manifest=linkedMapOf<String,String>();val covers=linkedSetOf<String>();val nodes=opf.getElementsByTagNameNS("*","item");for(i in 0 until nodes.length){val n=nodes.item(i);val id=n.attributes?.getNamedItem("id")?.nodeValue?:continue;val href=n.attributes?.getNamedItem("href")?.nodeValue?:continue;manifest[id]=join(base,href);val props=n.attributes?.getNamedItem("properties")?.nodeValue?:"";if("cover-image" in props) covers+=join(base,href)}
  val meta=opf.getElementsByTagNameNS("*","meta");for(i in 0 until meta.length){val n=meta.item(i);if(n.attributes?.getNamedItem("name")?.nodeValue=="cover")n.attributes?.getNamedItem("content")?.nodeValue?.let{manifest[it]?.let(covers::add)}}
  val spine=opf.getElementsByTagNameNS("*","itemref");val chapters=mutableListOf<Chapter>();for(i in 0 until spine.length){val id=spine.item(i).attributes?.getNamedItem("idref")?.nodeValue?:continue;val path=manifest[id]?:continue;val raw=entries[path]?.decodeToString()?:continue;val d=doc(raw);val heading=text(d,"//*[local-name()='h1' or local-name()='title']");val body=d.documentElement.textContent.orEmpty().replace(Regex("\\s+")," ").trim();val clean=extractText(raw);chapters+=Chapter(heading.ifBlank{"Chapter ${chapters.size+1}"},clean,clean.split(Regex("\\s+")).count{it.isNotBlank()}) }
  if(chapters.isEmpty())error("No readable chapters");return ParsedEpub(title,author,chapters,covers.firstNotNullOfOrNull{entries[it]})
 }
 fun parse(file:File)=parse(file.readBytes())
 private fun join(a:String,b:String)=java.nio.file.Paths.get("/$a",b).normalize().toString().removePrefix("/")
 private fun doc(s:String)=DocumentBuilderFactory.newInstance().apply{isNamespaceAware=true}.newDocumentBuilder().parse(InputSource(StringReader(s)))
 private fun text(d:org.w3c.dom.Document,x:String)=runCatching{d.evaluate(x).trim()}.getOrDefault("")
 private fun extractText(raw:String):String { val s=raw.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"),"").replace(Regex("(?i)</(p|div|h[1-6]|li|br)[^>]*>"),"\n\n").replace(Regex("(?s)<[^>]*>"),"").replace("&nbsp;"," ").replace("&amp;","&").replace("&lt;","<").replace("&gt;",">").replace("&quot;", "\"").replace("&#39;","'").replace(Regex("&#(\\d+);")){runCatching{it.groupValues[1].toInt().toChar().toString()}.getOrDefault("")};return s.replace(Regex("[ \\t]+")," ").replace(Regex("\\n[ \\t]*\\n+"),"\n\n").trim() }
}
private fun org.w3c.dom.Document.evaluate(expr:String)=javax.xml.xpath.XPathFactory.newInstance().newXPath().evaluate(expr,this)

data class PdfMetadata(val pageCount:Int,val title:String,val author:String)
object PdfInfo { fun parse(bytes:ByteArray):PdfMetadata {val s=bytes.toString(Charsets.ISO_8859_1);require(s.startsWith("%PDF"));val pages=Regex("/Type\\s*/Page(?!s)\\b").findAll(s).count();val info=Regex("/Title\\s*\\(([^)]*)\\)").find(s)?.groupValues?.get(1).orEmpty();val author=Regex("/Author\\s*\\(([^)]*)\\)").find(s)?.groupValues?.get(1).orEmpty();return PdfMetadata(pages,info,author)} }
data class Mp3Metadata(val title:String,val author:String,val chapters:List<Chapter>,val durationMs:Long,val album:String="")
object Mp3Parser { fun parse(bytes:ByteArray,durationMs:Long=0):Mp3Metadata {require(bytes.size>10&&bytes.copyOfRange(0,3).decodeToString()=="ID3");val version=bytes[3].toInt() and 255;require(version==3||version==4);val size=sync(bytes,6);var p=10;var title="";var artist="";var album="";val chapters=mutableListOf<Chapter>();val end=minOf(bytes.size,10+size);while(p+10<=end){val id=bytes.copyOfRange(p,p+4).decodeToString();val len=if(version==4)sync(bytes,p+4) else ByteBuffer.wrap(bytes,p+4,4).order(ByteOrder.BIG_ENDIAN).int; if(id.all{it=='\u0000'}||len<=0)break;val a=p+10;val z=minOf(end,a+len);if(z>a)when(id){"TIT2"->title=frameText(bytes,a,z);"TPE1"->artist=frameText(bytes,a,z);"TALB"->album=frameText(bytes,a,z);"CHAP"->{val zero=(a until z).firstOrNull{bytes[it].toInt()==0}?:z;val st=uint(bytes,zero+1);val en=uint(bytes,zero+5);var q=zero+17;var name="";while(q+10<=z){val fid=bytes.copyOfRange(q,q+4).decodeToString();val fl=ByteBuffer.wrap(bytes,q+4,4).int;if(fl<=0||q+10+fl>z)break;if(fid=="TIT2")name=frameText(bytes,q+10,q+10+fl);q+=10+fl};chapters+=Chapter(name.ifBlank{"Chapter ${chapters.size+1}"},"",0,st,en)}};p=a+len};val dur=if(durationMs>0)durationMs else estimateMp3DurationMs(bytes);return Mp3Metadata(title,artist,chapters.ifEmpty{listOf(Chapter("Chapter 1","",0,0,dur))},dur,album) };private fun sync(b:ByteArray,p:Int)=((b[p].toInt()and 127) shl 21) or ((b[p+1].toInt()and 127) shl 14) or ((b[p+2].toInt()and 127) shl 7) or (b[p+3].toInt()and 127);private fun uint(b:ByteArray,p:Int)=ByteBuffer.wrap(b,p,4).order(ByteOrder.BIG_ENDIAN).int.toLong()and 0xffffffffL;private fun frameText(b:ByteArray,a:Int,z:Int):String {val enc=b[a].toInt()and 255;return runCatching{String(b,a+1,z-a-1,if(enc==3)Charsets.UTF_8 else Charsets.ISO_8859_1).trim('\u0000')}.getOrDefault("")} }

data class M4bMetadata(val title:String,val author:String,val durationMs:Long,val chapters:List<Chapter>)
object M4bParser {
 // ffmpeg's chpl chapter atom layouts vary between muxer versions; this parser deliberately falls back to one timed chapter when it cannot validate the complete atom.
 fun parse(bytes:ByteArray):M4bMetadata {require(bytes.size>16);val boxes=walk(bytes,0,bytes.size);require(boxes.any{it.first=="ftyp"});val mvhd=boxes.firstOrNull{it.first=="mvhd"}?.let{bytes.copyOfRange(it.second,it.third)};var duration=0L;if(mvhd!=null&&mvhd.size>=20){val version=mvhd[0].toInt();val off=if(version==1)24 else 12;if(mvhd.size>=off+12){val scale=u32(mvhd,off);val units=if(version==1)u64(mvhd,off+4) else u32(mvhd,off+4);if(scale>0)duration=(units*1000/scale).coerceAtLeast(0)}}
  val all=bytes.toString(Charsets.ISO_8859_1)
  fun tag(key:String):String = Regex("(?s)\\u0000${key}\\u0000.{0,4}?\\u0000?([^\\u0000]{1,128})").find(all)?.groupValues?.get(1)?.trim().orEmpty()
  val title=tag("\u00a9nam").ifEmpty{findIlstText(bytes,"\u00a9nam")};val artist=tag("\u00a9ART").ifEmpty{findIlstText(bytes,"\u00a9ART")};val chpl=boxes.firstOrNull{it.first=="chpl"};val chapters=chpl?.let{parseChpl(bytes,it.second,it.third,duration)}?.takeIf{it.isNotEmpty()}?:listOf(Chapter("Chapter 1","",0,0,duration));return M4bMetadata(title,artist,duration,chapters) }
 private data class B(val first:String,val second:Int,val third:Int)
 private fun walk(b:ByteArray,start:Int,end:Int):List<B>{val out=mutableListOf<B>();var p=start;while(p+8<=end){var size=u32(b,p).toInt();val type=b.copyOfRange(p+4,p+8).decodeToString();var header=8;if(size==1&&p+16<=end){size=u64(b,p+8).toInt();header=16};if(size<header||p+size>end)break;out+=B(type,p+header,p+size);if(type in listOf("moov","udta","meta","ilst")){val skip=if(type=="meta")4 else 0;out+=walk(b,p+header+skip,p+size)};p+=size};return out}
 private fun parseChpl(b:ByteArray,a:Int,z:Int,dur:Long):List<Chapter>?=runCatching{var p=a+8;if(p>=z)return null;val n=b[p++].toInt()and 255;if(n !in 1..100)return null;val starts=mutableListOf<Pair<Long,String>>();repeat(n){if(p+9>z)return null;val ticks=u64(b,p);p+=8;val l=b[p++].toInt()and 255;if(p+l>z)return null;val name=String(b,p,l,Charsets.UTF_8);p+=l;starts+=((ticks/10_000_000L) to name)};starts.mapIndexed{i,x->Chapter(x.second,"",0,x.first,starts.getOrNull(i+1)?.first?:dur)} }.getOrNull()
 private fun findIlstText(b:ByteArray,key:String):String { val s=b.toString(Charsets.ISO_8859_1);val idx=s.indexOf(key);if(idx<0)return "";val data=s.indexOf("data",idx+4);if(data<0||data+16>b.size)return "";val len=u32(b,data-4).toInt();return if(len>16&&data+len-8<=b.size)String(b,data+12,len-16,Charsets.UTF_8).trim('\u0000') else "" }
 private fun u32(b:ByteArray,p:Int)=ByteBuffer.wrap(b,p,4).order(ByteOrder.BIG_ENDIAN).int.toLong()and 0xffffffffL
 private fun u64(b:ByteArray,p:Int)=ByteBuffer.wrap(b,p,8).order(ByteOrder.BIG_ENDIAN).long.coerceAtLeast(0)
}


/** Estimate MP3 duration from the first MPEG audio frame's bitrate.
 *  Exact for constant-bitrate files (LibriVox ships 64 kbps CBR);
 *  a close estimate for VBR. Returns 0 when no frame is found. */
fun estimateMp3DurationMs(bytes: ByteArray): Long {
    var start = 0
    if (bytes.size > 10 && bytes.copyOfRange(0, 3).decodeToString() == "ID3") {
        val size = ((bytes[6].toInt() and 127) shl 21) or ((bytes[7].toInt() and 127) shl 14) or
            ((bytes[8].toInt() and 127) shl 7) or (bytes[9].toInt() and 127)
        start = 10 + size
    }
    // MPEG1 Layer III bitrates (kbps) by index 1..14.
    val bitrates = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    var i = start
    val limit = minOf(bytes.size - 4, start + 64 * 1024)
    while (i < limit) {
        val b0 = bytes[i].toInt() and 255
        val b1 = bytes[i + 1].toInt() and 255
        val b2 = bytes[i + 2].toInt() and 255
        // Frame sync, MPEG1 (bits 4-3 = 11), Layer III (bits 2-1 = 01).
        if (b0 == 0xFF && (b1 and 0xE6) == 0xE2) {
            val idx = (b2 shr 4) and 15
            if (idx in 1..14) {
                val audioBytes = (bytes.size - i).toLong()
                return audioBytes * 8 / bitrates[idx]
            }
        }
        i++
    }
    return 0
}

data class ChapterFile(val name: String, val bytes: ByteArray)

/** A zip of chapter audio files (the LibriVox download shape). */
object ZipAudioParser {
    private const val MAX_ENTRIES = 2000
    private const val MAX_TOTAL_BYTES = 2_000_000_000L
    private const val MAX_ENTRY_BYTES = 512_000_000L
    private val AUDIO_EXTS = setOf("mp3", "m4a", "m4b")

    data class Parsed(val title: String, val author: String,
                      val chapters: List<Chapter>, val files: List<ChapterFile>,
                      val durationMs: Long)

    /** True when [name] is a plain relative path that cannot escape a folder. */
    fun isSafeEntryName(name: String): Boolean {
        if (name.isBlank() || name.startsWith("/") || name.startsWith("\\")) return false
        if (Regex("^[A-Za-z]:").containsMatchIn(name)) return false
        return name.split('/', '\\').none { it == ".." }
    }

    private fun naturalKey(name: String): List<Comparable<*>> =
        Regex("\\d+|\\D+").findAll(name.lowercase()).map { m ->
            val v = m.value
            if (v[0].isDigit()) v.toLongOrNull() ?: Long.MAX_VALUE else v
        }.toList()

    @Suppress("UNCHECKED_CAST")
    private val naturalComparator = Comparator<String> { a, b ->
        val ka = naturalKey(a); val kb = naturalKey(b)
        var r = 0
        for (i in 0 until minOf(ka.size, kb.size)) {
            val x = ka[i]; val y = kb[i]
            r = when {
                x is Long && y is Long -> x.compareTo(y)
                x is String && y is String -> x.compareTo(y)
                x is Long -> -1
                else -> 1
            }
            if (r != 0) break
        }
        if (r != 0) r else ka.size.compareTo(kb.size)
    }

    fun parse(bytes: ByteArray, fallbackTitle: String): Parsed {
        val audio = mutableListOf<Pair<String, ByteArray>>()
        var entries = 0
        var total = 0L
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries++
                if (entries > MAX_ENTRIES) error("That archive has too many files in it.")
                if (entry.isDirectory) continue
                val name = entry.name.replace('\\', '/')
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext !in AUDIO_EXTS) continue
                if (!isSafeEntryName(name)) continue
                val data = zip.readBytes()
                if (data.size > MAX_ENTRY_BYTES) error("One chapter in that archive is too large.")
                total += data.size
                if (total > MAX_TOTAL_BYTES) error("That archive is too large to import.")
                audio += name.substringAfterLast('/') to data
            }
        }
        if (audio.isEmpty()) error("No audio chapters were found in that archive.")
        val ordered = audio.sortedWith(compareBy(naturalComparator) { it.first })
        val chapters = mutableListOf<Chapter>()
        val files = mutableListOf<ChapterFile>()
        var bookTitle = ""
        var bookAuthor = ""
        var cursor = 0L
        ordered.forEachIndexed { index, (name, data) ->
            val ext = name.substringAfterLast('.', "").lowercase()
            var chapterTitle = ""
            var duration = 0L
            if (ext == "mp3") {
                val meta = runCatching { Mp3Parser.parse(data) }.getOrNull()
                if (meta != null) {
                    chapterTitle = meta.title
                    duration = meta.durationMs
                    if (bookTitle.isBlank()) bookTitle = meta.album
                    if (bookAuthor.isBlank()) bookAuthor = meta.author
                } else {
                    duration = estimateMp3DurationMs(data)
                }
            } else {
                val meta = runCatching { M4bParser.parse(data) }.getOrNull()
                if (meta != null) {
                    chapterTitle = meta.title
                    duration = meta.durationMs
                    if (bookAuthor.isBlank()) bookAuthor = meta.author
                }
            }
            if (chapterTitle.isBlank()) {
                chapterTitle = name.substringBeforeLast('.')
                    .replace(Regex("[_\\-]+"), " ").trim()
                    .ifBlank { "Chapter ${index + 1}" }
            }
            val storedName = "chapter-%03d.%s".format(index + 1, ext)
            chapters += Chapter(chapterTitle, "", 0, cursor, cursor + duration, storedName)
            files += ChapterFile(storedName, data)
            cursor += duration
        }
        return Parsed(
            title = bookTitle.ifBlank { fallbackTitle },
            author = bookAuthor,
            chapters = chapters, files = files, durationMs = cursor
        )
    }
}

/** Write chapter files under [dir]; refuses any name that would escape it. */
fun writeChapterFiles(dir: File, files: List<ChapterFile>): List<File> {
    dir.mkdirs()
    val root = dir.canonicalFile
    return files.map { file ->
        require(ZipAudioParser.isSafeEntryName(file.name)) { "Unsafe chapter name" }
        val dest = File(root, file.name).canonicalFile
        require(dest.path.startsWith(root.path + File.separator)) { "Unsafe chapter path" }
        dest.parentFile?.mkdirs()
        dest.writeBytes(file.bytes)
        dest
    }
}

data class ImportResult(
    val book: Book?, val failureReason: String?,
    val chapterFiles: List<ChapterFile> = emptyList()
)

object Importer {
    fun import(filename: String, bytes: ByteArray, sourceUri: String = filename): ImportResult = try {
        val ext = filename.substringAfterLast('.', "").lowercase()
        val title = filename.substringAfterLast('/').substringBeforeLast('.')
            .replace(Regex("[_\\-]+"), " ").trim()
        val isZip = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        var chapterFiles: List<ChapterFile> = emptyList()
        val book = when {
            ext == "epub" -> epubBook(bytes, sourceUri)
            ext == "zip" -> zipBook(bytes, title, sourceUri).also { chapterFiles = it.second }.first
            isZip -> {
                // An EPUB is a zip with META-INF/container.xml; anything
                // else in a zip is treated as chapter audio. This also
                // covers downloads named ".mp3" that are really zips.
                if (looksLikeEpub(bytes)) epubBook(bytes, sourceUri)
                else zipBook(bytes, title, sourceUri).also { chapterFiles = it.second }.first
            }
            ext == "pdf" || startsWith(bytes, "%PDF") -> PdfInfo.parse(bytes).let {
                Book(UUID.randomUUID().toString(), it.title.ifBlank { title }, it.author,
                    BookKind.EBOOK, sourceUri, pageCount = it.pageCount)
            }
            ext == "mp3" || startsWith(bytes, "ID3") -> Mp3Parser.parse(bytes).let {
                Book(UUID.randomUUID().toString(), it.title.ifBlank { title }, it.author,
                    BookKind.AUDIOBOOK, sourceUri, chapters = it.chapters, durationMs = it.durationMs)
            }
            ext in listOf("m4b", "m4a") ||
                (bytes.size > 8 && bytes.copyOfRange(4, 8).decodeToString() == "ftyp") ->
                M4bParser.parse(bytes).let {
                    Book(UUID.randomUUID().toString(), it.title.ifBlank { title }, it.author,
                        BookKind.AUDIOBOOK, sourceUri, chapters = it.chapters, durationMs = it.durationMs)
                }
            else -> error("Unsupported file")
        }
        ImportResult(book, null, chapterFiles)
    } catch (e: Throwable) {
        ImportResult(null, e.message?.takeIf { it.isNotBlank() } ?: "Could not read this file")
    }

    private fun startsWith(bytes: ByteArray, prefix: String): Boolean =
        bytes.size >= prefix.length &&
            bytes.copyOfRange(0, prefix.length).decodeToString() == prefix

    private fun looksLikeEpub(bytes: ByteArray): Boolean = runCatching {
        ZipInputStream(bytes.inputStream()).use { zip ->
            var checked = 0
            while (checked < 64) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "META-INF/container.xml") return@use true
                checked++
            }
            false
        }
    }.getOrDefault(false)

    private fun epubBook(bytes: ByteArray, sourceUri: String): Book =
        EpubParser.parse(bytes).let {
            Book(UUID.randomUUID().toString(), it.title, it.author, BookKind.EBOOK,
                sourceUri, it.cover?.let { "embedded" }, it.chapters)
        }

    private fun zipBook(
        bytes: ByteArray, title: String, sourceUri: String
    ): Pair<Book, List<ChapterFile>> {
        val parsed = ZipAudioParser.parse(bytes, title)
        val book = Book(
            UUID.randomUUID().toString(), parsed.title, parsed.author,
            BookKind.AUDIOBOOK, sourceUri,
            chapters = parsed.chapters, durationMs = parsed.durationMs
        )
        return book to parsed.files
    }
}
