package com.oneshelf.reader.core

import java.io.File

class LibraryStore(private val file:File) {
    private val lock=Any()
    // Progress lives in its own small file written immediately on every
    // place change. 1.0 queued whole-library JSON writes (all chapter
    // text) behind each other, so leaving/killing the app could land an
    // older save last and reset the reader to page one.
    private val progressFile=File(file.parentFile,"progress.json")
    fun load():LibraryState = synchronized(lock) {
        val base=try { decode(Json.parse(file.readText()) as Map<*,*>) } catch (_:Throwable) { LibraryState() }
        val saved=try {
            val m=Json.parse(progressFile.readText()) as Map<*,*>
            m.entries.associate { (k,v)->
                val a=v as? List<*> ?: emptyList<Any?>()
                fun num(i:Int)=(a.getOrNull(i) as? Number)?.toLong()?:0L
                fun dbl(i:Int)=(a.getOrNull(i) as? Number)?.toDouble()?:0.0
                k.toString() to Progress(num(0).toInt(),dbl(1),num(2),num(3).toInt(),num(4))
            }
        } catch (_:Throwable) { emptyMap() }
        if(saved.isEmpty()) base else base.copy(progress=base.progress+saved)
    }
    fun saveProgress(progress:Map<String,Progress>) { synchronized(lock) {
        progressFile.parentFile?.mkdirs()
        val tmp=File(progressFile.parentFile,progressFile.name+".tmp")
        tmp.writeText(Json.stringify(progress.mapValues { progress(it.value) }))
        try { java.nio.file.Files.move(tmp.toPath(),progressFile.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE,java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
        catch (_:java.nio.file.AtomicMoveNotSupportedException) { java.nio.file.Files.move(tmp.toPath(),progressFile.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
    } }
    // Saves can race (progress ticks vs import): serialize them and give
    // each its own temp file so one move cannot steal another's temp.
    fun save(state:LibraryState) { synchronized(lock) { file.parentFile?.mkdirs(); val tmp=File(file.parentFile,file.name+"."+java.util.UUID.randomUUID()+".tmp"); try { tmp.writeText(Json.stringify(encode(state))); try { java.nio.file.Files.move(tmp.toPath(),file.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE,java.nio.file.StandardCopyOption.REPLACE_EXISTING) } catch (_:java.nio.file.AtomicMoveNotSupportedException) { java.nio.file.Files.move(tmp.toPath(),file.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING) } } finally { tmp.delete() } } }
    fun add(book:Book):Boolean { val s=load(); if(s.books.any { dedupeKey(it)==dedupeKey(book) || it.sourceUri==book.sourceUri }) return false; save(s.copy(books=s.books+book,progress=if(book.pageCount>0) s.progress+ (book.id to Progress(page=1)) else s.progress)); return true }
    private fun encode(s:LibraryState)=mapOf("books" to s.books.map(::book),"progress" to s.progress.mapValues { progress(it.value) },"bookmarks" to s.bookmarks.map { mapOf("bookId" to it.bookId,"label" to it.label,"progress" to progress(it.progress)) },"pairings" to s.pairings.map { mapOf("ebookId" to it.ebookId,"audiobookId" to it.audiobookId,"syncOffsetFraction" to it.syncOffsetFraction,"pinnedAnchors" to it.pinnedAnchors.map { a->listOf(a.audioMs,a.chapterIndex,a.fraction) }) },"reader" to mapOf("theme" to s.readerSettings.theme,"paged" to s.readerSettings.paged,"animation" to s.readerSettings.animation,"fontSizeSp" to s.readerSettings.fontSizeSp,"lineSpacing" to s.readerSettings.lineSpacing,"marginDp" to s.readerSettings.marginDp,"fontChoice" to s.readerSettings.fontChoice),"player" to s.playerSettings.mapValues { listOf(it.value.speed,it.value.skipBackSec,it.value.skipForwardSec) },"voice" to s.voiceChoice,"external" to s.externalEntries.map(::book),"shelfSort" to s.shelfSort,"lastOpened" to s.lastOpenedBookId)
    private fun book(b:Book)=mapOf("id" to b.id,"title" to b.title,"author" to b.author,"kind" to b.kind.name,"sourceUri" to b.sourceUri,"coverPath" to b.coverPath,"chapters" to b.chapters.map { listOf(it.title,it.text,it.wordCount,it.audioStartMs,it.audioEndMs,it.audioFile) },"durationMs" to b.durationMs,"pageCount" to b.pageCount,"service" to b.externalService?.name,"addedAt" to b.addedAt)
    private fun progress(p:Progress)=listOf(p.chapterIndex,p.fractionInChapter,p.audioPositionMs,p.page,p.updatedAt)
    private fun decode(m:Map<*,*>):LibraryState { fun list(v:Any?)=v as? List<*> ?: emptyList<Any?>()
        fun obj(v:Any?)=v as? Map<*,*> ?: emptyMap<Any?,Any?>()
        fun str(v:Any?,d:String="")=v as? String ?: d
        fun num(v:Any?,d:Long=0)= (v as? Number)?.toLong()?:d
        fun dbl(v:Any?,d:Double=0.0)=(v as? Number)?.toDouble()?:d
        fun prog(v:Any?):Progress { val a=list(v); return Progress(num(a.getOrNull(0)).toInt(),dbl(a.getOrNull(1)),num(a.getOrNull(2)),num(a.getOrNull(3)).toInt(),num(a.getOrNull(4))) }
        fun bk(v:Any?):Book { val o=obj(v); val chapters=list(o["chapters"]).map { x->val a=list(x); Chapter(str(a.getOrNull(0)),str(a.getOrNull(1)),num(a.getOrNull(2)).toInt(),num(a.getOrNull(3)),num(a.getOrNull(4)),str(a.getOrNull(5))) }; return Book(str(o["id"]),str(o["title"]),str(o["author"]),runCatching{BookKind.valueOf(str(o["kind"]))}.getOrDefault(BookKind.EBOOK),str(o["sourceUri"]),o["coverPath"] as? String,chapters,num(o["durationMs"]),num(o["pageCount"]).toInt(),(o["service"] as? String)?.let{runCatching{ExternalService.valueOf(it)}.getOrNull()},num(o["addedAt"])) }
        val r=obj(m["reader"]); val ps=list(m["pairings"]).map { x->val o=obj(x); Pairing(str(o["ebookId"]),str(o["audiobookId"]),dbl(o["syncOffsetFraction"]),list(o["pinnedAnchors"]).map { a->val q=list(a); PinnedAnchor(num(q.getOrNull(0)),num(q.getOrNull(1)).toInt(),dbl(q.getOrNull(2))) }) }
        return LibraryState(list(m["books"]).map(::bk),obj(m["progress"]).entries.associate{str(it.key) to prog(it.value)},list(m["bookmarks"]).map { x->val o=obj(x); Bookmark(str(o["bookId"]),str(o["label"]),prog(o["progress"])) },ps,ReaderSettings(str(r["theme"],"light"),r["paged"] as? Boolean ?: true,str(r["animation"],"none"),dbl(r["fontSizeSp"],18.0).toFloat(),dbl(r["lineSpacing"],1.4).toFloat(),num(r["marginDp"],24).toInt(),str(r["fontChoice"],"serif")),obj(m["player"]).mapNotNull{(k,v)->val a=list(v); if(a.size<3)null else str(k) to PlayerSettings(dbl(a[0],1.0).toFloat(),num(a[1],15).toInt(),num(a[2],30).toInt())}.toMap(),str(m["voice"]),list(m["external"]).map(::bk),str(m["shelfSort"],"recent"),str(m["lastOpened"]))
    }
}
fun dedupeKey(b:Book)="${b.title.trim().lowercase().replace(Regex("\\s+")," ")}|${b.author.trim().lowercase().replace(Regex("\\s+")," ")}|${b.kind}"

private object Json {
    fun stringify(v:Any?):String=when(v){null->"null";is String->"\""+v.replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n").replace("\r","\\r")+"\"";is Number,is Boolean->v.toString();is Map<*,*>->v.entries.joinToString(",","{","}"){stringify(it.key.toString())+":"+stringify(it.value)};is Iterable<*>->v.joinToString(",","[","]"){stringify(it)};else->stringify(v.toString())}
    fun parse(s:String):Any?=Parser(s).parse()
    private class Parser(val s:String){var i=0; fun parse():Any?{skip();val x=value();skip();if(i!=s.length)error("trailing");return x};fun skip(){while(i<s.length&&s[i].isWhitespace())i++};fun value():Any?{skip();return when(s[i]){'{'->obj();'['->arr();'"'->str();'t'->{i+=4;true};'f'->{i+=5;false};'n'->{i+=4;null};else->number()}};fun obj():Map<String,Any?>{i++;val m=linkedMapOf<String,Any?>();skip();if(s[i]=='}'){i++;return m};while(true){skip();val k=str();skip();i++;m[k]=value();skip();if(s[i]=='}'){i++;return m};i++}};fun arr():List<Any?>{i++;val a=mutableListOf<Any?>();skip();if(s[i]==']'){i++;return a};while(true){a+=value();skip();if(s[i]==']'){i++;return a};i++}};fun str():String{i++;val b=StringBuilder();while(i<s.length){val c=s[i++];if(c=='"')return b.toString();if(c=='\\'){val e=s[i++];b.append(when(e){'n'->'\n';'r'->'\r';'t'->'\t';else->e})}else b.append(c)};error("string")};fun number():Number{val st=i;while(i<s.length&&s[i] in "-+0123456789.eE")i++;val z=s.substring(st,i);return z.toLongOrNull()?:z.toDouble()}}
}
