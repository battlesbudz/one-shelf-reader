package com.oneshelf.reader.core

import kotlin.math.*

fun search(books:List<Book>,query:String):List<Book> =
    if(query.isBlank()) books else searchLibrary(books,query).map { it.book }
fun filterBooks(books:List<Book>,filter:ShelfFilter,pairings:List<Pairing> = emptyList()):List<Book> { val paired=pairings.flatMap{listOf(it.ebookId,it.audiobookId)}.toSet(); return books.filter { b->when(filter){ShelfFilter.ALL->true;ShelfFilter.EBOOKS->b.kind==BookKind.EBOOK||b.id in paired&&b.kind==BookKind.AUDIOBOOK;ShelfFilter.AUDIOBOOKS->b.kind==BookKind.AUDIOBOOK||b.id in paired&&b.kind==BookKind.EBOOK;ShelfFilter.EXTERNAL->b.kind==BookKind.EXTERNAL} } }
fun normalizeTitle(s:String):String=s.substringBefore(':').substringBefore('—').lowercase().replace(Regex("\\b(unabridged|abridged|a novel|edition|revised|illustrated|complete)\\b")," ").replace(Regex("[^\\p{L}\\p{N} ]")," ").replace(Regex("\\s+")," ").trim().removePrefix("the ").trim()
fun normalizeAuthor(s:String):String { if(s.contains(",")){val parts=s.split(",",limit=2);val surname=parts[0].lowercase().replace(Regex("[^\\p{L}]"),"");val initial=parts[1].firstOrNull{it.isLetter()}?.lowercaseChar();return if(initial==null) surname else "$surname $initial"}; val w=s.lowercase().replace(Regex("[^\\p{L} ]")," ").trim().split(Regex("\\s+")).filter{it.isNotEmpty()}; if(w.isEmpty())return ""; val surname=w.last(); val initial=w.first().first(); return "$surname $initial" }
fun matchScore(ebook:Book,audio:Book):MatchStrength { val t=normalizeTitle(ebook.title);val u=normalizeTitle(audio.title);val a=normalizeAuthor(ebook.author);val b=normalizeAuthor(audio.author);if(t.isNotEmpty()&&t==u&&a.isNotEmpty()&&a==b)return MatchStrength.STRONG;if(t.isNotEmpty()&&t==u||a.isNotEmpty()&&a==b&&tokenSimilarity(t,u)>=.6)return MatchStrength.WEAK;return MatchStrength.NONE }
private fun tokenSimilarity(a:String,b:String):Double { val x=a.split(' ').filter{it.isNotBlank()}.toSet();val y=b.split(' ').filter{it.isNotBlank()}.toSet();return if(x.isEmpty()||y.isEmpty())0.0 else x.intersect(y).size.toDouble()/max(x.size,y.size) }
fun pair(state:LibraryState,eBookId:String,audioBookId:String):LibraryState { require(state.books.any{it.id==eBookId&&it.kind==BookKind.EBOOK}&&state.books.any{it.id==audioBookId&&it.kind==BookKind.AUDIOBOOK});return state.copy(pairings=state.pairings.filterNot{it.ebookId==eBookId||it.audiobookId==audioBookId}+Pairing(eBookId,audioBookId)) }
fun unpair(state:LibraryState,eBookId:String,audioBookId:String):LibraryState=state.copy(pairings=state.pairings.filterNot{it.ebookId==eBookId&&it.audiobookId==audioBookId})
data class SyncResult(val chapterIndex:Int,val fractionInChapter:Double,val degraded:Boolean)
private fun words(c:Chapter)=max(1,c.wordCount)
fun audioToText(audioChapters:List<Chapter>,ebookChapters:List<Chapter>,positionMs:Long,offset:Double=0.0):SyncResult {
 if(ebookChapters.isEmpty()) return SyncResult(0,0.0,true)
 val totalMs=audioChapters.lastOrNull()?.audioEndMs?.takeIf{it>0} ?: audioChapters.sumOf{max(0,it.audioEndMs-it.audioStartMs)}
 val pos=positionMs.coerceAtLeast(0); val wild=abs(audioChapters.size-ebookChapters.size)>max(1,ebookChapters.size/2)
 if(audioChapters.isEmpty()||audioChapters.size==1||wild){val wordsTotal=ebookChapters.sumOf(::words).coerceAtLeast(1);var remain=(((if(totalMs>0)pos.toDouble()/totalMs else 0.0)+offset).coerceIn(0.0,1.0))*wordsTotal;for((i,c)in ebookChapters.withIndex()){if(remain<=words(c)||i==ebookChapters.lastIndex)return SyncResult(i,(remain/words(c)).coerceIn(0.0,1.0),true);remain-=words(c)}}
 val ai=audioChapters.indexOfLast{pos>=it.audioStartMs}.coerceAtLeast(0).coerceAtMost(audioChapters.lastIndex);val a=audioChapters[ai];val dur=max(1,a.audioEndMs-a.audioStartMs);val f=(((pos-a.audioStartMs).toDouble()/dur)+offset).coerceIn(0.0,1.0)
 val titleStart=ebookChapters.indexOfFirst{normalizeTitle(it.title)==normalizeTitle(audioChapters.first().title)}
 val ei=if(titleStart>=0&&titleStart+ai<ebookChapters.size)titleStart+ai else if(audioChapters.size==ebookChapters.size)ai else (ai.toDouble()*ebookChapters.size/audioChapters.size).toInt().coerceIn(0,ebookChapters.lastIndex)
 return SyncResult(ei,f,false)
}
fun textToAudio(audioChapters:List<Chapter>,ebookChapters:List<Chapter>,chapterIndex:Int,fractionInChapter:Double,offset:Double=0.0):Long {
 if(audioChapters.isEmpty())return 0
 val ci=chapterIndex.coerceIn(0,ebookChapters.lastIndex.coerceAtLeast(0));val f=(if(fractionInChapter.isFinite())fractionInChapter else 0.0).coerceIn(0.0,1.0);val wild=abs(audioChapters.size-ebookChapters.size)>max(1,ebookChapters.size/2)
 if(audioChapters.size==1||wild){val total=ebookChapters.sumOf(::words).coerceAtLeast(1);val before=ebookChapters.take(ci).sumOf(::words);val global=((before+f*words(ebookChapters.getOrNull(ci)?:Chapter(wordCount=1)))/total+offset).coerceIn(0.0,1.0);val end=audioChapters.last().audioEndMs;return (global*end).roundToLong().coerceIn(0,end)}
 val titleStart=ebookChapters.indexOfFirst{normalizeTitle(it.title)==normalizeTitle(audioChapters.first().title)}
 val ai=if(titleStart>=0&&ci>=titleStart&&ci-titleStart<audioChapters.size)ci-titleStart else if(audioChapters.size==ebookChapters.size)ci else (ci.toDouble()*audioChapters.size/ebookChapters.size).toInt().coerceIn(0,audioChapters.lastIndex)
 val a=audioChapters[ai];return (a.audioStartMs+(f-offset).coerceIn(0.0,1.0)*(a.audioEndMs-a.audioStartMs)).roundToLong().coerceIn(a.audioStartMs,a.audioEndMs)
}
fun syncHere(audioChapters:List<Chapter>,ebookChapters:List<Chapter>,audioMs:Long,chapterIndex:Int,fraction:Double):Double { val base=audioToText(audioChapters,ebookChapters,audioMs,0.0); val target=(chapterIndex.coerceIn(0,ebookChapters.lastIndex.coerceAtLeast(0))+fraction.coerceIn(0.0,1.0))/ebookChapters.size.coerceAtLeast(1); val existing=(base.chapterIndex+base.fractionInChapter)/ebookChapters.size.coerceAtLeast(1);return (target-existing).coerceIn(-1.0,1.0) }
data class Sentence(val index:Int,val text:String,val start:Int,val end:Int)
fun segmentSentences(text:String):List<Sentence> { val out=mutableListOf<Sentence>();val re=Regex("(?s).*?[.!?]+(?:[\\\"'”’)]*)?(?=\\s|$)");var cursor=0;for(m in re.findAll(text)){val raw=m.value.trim();if(raw.isNotEmpty()){val start=text.indexOf(raw,cursor).let{if(it<0)cursor else it};out+=Sentence(out.size,raw,start,start+raw.length);cursor=start+raw.length}};if(cursor<text.length&&text.substring(cursor).isNotBlank()){val start=text.indexOfFirstFrom(cursor){!it.isWhitespace()};out+=Sentence(out.size,text.substring(start).trim(),start,text.length)};return out }
private fun String.indexOfFirstFrom(start:Int,p:(Char)->Boolean)= (start until length).firstOrNull{p(this[it])}?:start
class SleepTimer(private val now:()->Long,private val endChapter:Long?=null,minutes:Int?=null,startedAt:Long=now()){private val deadline=minutes?.let{startedAt+it.coerceAtLeast(0)*60_000L};fun remaining(at:Long=now()):Long=if(endChapter!=null)(endChapter-at).coerceAtLeast(0) else ((deadline?:at)-at).coerceAtLeast(0);fun shouldStop(at:Long=now())=remaining(at)==0L}

/** Global book position from a playlist window (chapter file) position. */
fun playlistPositionMs(chapters: List<Chapter>, windowIndex: Int, windowPositionMs: Long): Long {
    val chapter = chapters.getOrNull(windowIndex) ?: return windowPositionMs.coerceAtLeast(0)
    return chapter.audioStartMs + windowPositionMs.coerceAtLeast(0)
}

/** Playlist window + offset for a global book position. */
fun playlistSeekTarget(chapters: List<Chapter>, globalMs: Long): Pair<Int, Long> {
    if (chapters.isEmpty()) return 0 to globalMs.coerceAtLeast(0)
    val index = chapters.indexOfLast { globalMs >= it.audioStartMs }.coerceAtLeast(0)
    return index to (globalMs - chapters[index].audioStartMs).coerceAtLeast(0)
}

// ---------------------------------------------------------------------------
// Shelf sorting + library search (real-use fixes, 2027-01-01).
// The 1.0 shelf sorted only by import time and library search was exact
// substring on title/author, so surname-only, out-of-order, partial, or
// messy-metadata queries found nothing.

/** Lowercase, strip accents, punctuation/underscores become spaces. */
fun normalizeSearchText(value: String): String {
    val decomposed = java.text.Normalizer.normalize(
        value.lowercase(), java.text.Normalizer.Form.NFD)
    return decomposed.replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .replace(Regex("\\s+"), " ").trim()
}

fun searchTokens(value: String): List<String> =
    normalizeSearchText(value).split(' ').filter { it.isNotBlank() }

/** Title sort key: normalized, leading article dropped. */
fun titleSortKey(title: String): String {
    val normalized = normalizeSearchText(title)
    return normalized.removePrefix("the ").removePrefix("a ")
        .removePrefix("an ").ifBlank { normalized }
}

/** Author sort key: surname first ("Austen, Jane" and "Jane Austen"
 *  both sort under Austen); unknown/blank authors sort last. */
fun authorSortKey(author: String): String {
    val normalized = normalizeSearchText(author)
    if (normalized.isBlank() || normalized == "unknown" ||
        normalized == "unknown author") return "zzzzzz"
    val surname = if (author.contains(",")) {
        normalizeSearchText(author.substringBefore(","))
            .split(' ').lastOrNull().orEmpty()
    } else {
        normalized.split(' ').lastOrNull().orEmpty()
    }
    return surname.ifBlank { normalized }
}

fun sortBooks(books: List<Book>, sort: ShelfSort): List<Book> = when (sort) {
    ShelfSort.RECENT -> books.sortedWith(
        compareByDescending<Book> { it.addedAt }
            .thenBy { titleSortKey(it.title) })
    ShelfSort.TITLE -> books.sortedWith(
        compareBy<Book> { titleSortKey(it.title) }
            .thenBy { authorSortKey(it.author) })
    ShelfSort.AUTHOR -> books.sortedWith(
        compareBy<Book> { authorSortKey(it.author) }
            .thenBy { titleSortKey(it.title) })
}

data class LibrarySearchHit(
    val book: Book,
    val score: Int,
    val matchedInText: Boolean = false,
    val snippet: String = ""
)

/**
 * Tokenized library search: every query token must match somewhere
 * (title, author, chapter title, or chapter text), any word order,
 * partial words match by prefix/substring, accents and case ignored.
 * Title/author matches rank above chapter-text matches, which are
 * labelled so the shelf can say "Found in text".
 */
fun searchLibrary(books: List<Book>, query: String): List<LibrarySearchHit> {
    val tokens = searchTokens(query)
    if (tokens.isEmpty()) return books.map { LibrarySearchHit(it, 0) }
    val phrase = tokens.joinToString(" ")
    val hits = mutableListOf<LibrarySearchHit>()
    for (book in books) {
        val title = normalizeSearchText(book.title)
        val author = normalizeSearchText(book.author)
        val titleTokens = title.split(' ').filter { it.isNotBlank() }
        val authorTokens = author.split(' ').filter { it.isNotBlank() }
        var score = 0
        var matchedInText = false
        var snippet = ""
        var allMatched = true
        for (token in tokens) {
            val inTitle = titleTokens.any { it.startsWith(token) } ||
                title.contains(token)
            val inAuthor = authorTokens.any { it.startsWith(token) } ||
                author.contains(token)
            when {
                inTitle && inAuthor -> score += 40
                inTitle -> score += 30
                inAuthor -> score += 25
                else -> {
                    val chapterHit = book.chapters.firstOrNull { chapter ->
                        normalizeSearchText(chapter.title).contains(token) ||
                            normalizeSearchText(chapter.text).contains(token)
                    }
                    if (chapterHit == null) { allMatched = false; break }
                    matchedInText = true
                    score += 5
                    if (snippet.isBlank()) {
                        val text = chapterHit.text
                        val at = normalizeSearchText(text).indexOf(token)
                        snippet = if (at >= 0) {
                            val start = (at - 40).coerceAtLeast(0)
                            val end = (at + token.length + 60)
                                .coerceAtMost(text.length)
                            (if (start > 0) "…" else "") +
                                text.substring(start, end).trim() +
                                if (end < text.length) "…" else ""
                        } else chapterHit.title
                    }
                }
            }
        }
        if (!allMatched) continue
        if (title.contains(phrase)) score += 50
        if (author.contains(phrase)) score += 35
        if (titleTokens.firstOrNull()?.startsWith(tokens.first()) == true)
            score += 5
        hits += LibrarySearchHit(book, score, matchedInText, snippet)
    }
    return hits.sortedWith(
        compareByDescending<LibrarySearchHit> { it.score }
            .thenBy { titleSortKey(it.book.title) })
}

// ---------------------------------------------------------------------------
// Exact reader place (real-use fix, 2027-01-01). Progress.page carries
// the exact page within the chapter (1-based) for EPUB reading and the
// PDF page for PDFs; fractionInChapter stays for sync/scroll/older
// saves. Opening the reader must never overwrite the saved place.

fun readerProgress(
    chapterIndex: Int, pageIndex: Int, pageCount: Int, previous: Progress
): Progress {
    val pages = pageCount.coerceAtLeast(1)
    val page = pageIndex.coerceIn(0, pages - 1)
    return previous.copy(
        chapterIndex = chapterIndex.coerceAtLeast(0),
        fractionInChapter = ((page + 0.5) / pages).coerceIn(0.0, 1.0),
        page = page + 1
    )
}

fun readerPageIndex(progress: Progress, pageCount: Int): Int {
    val pages = pageCount.coerceAtLeast(1)
    if (progress.page > 0) return (progress.page - 1).coerceIn(0, pages - 1)
    val fraction = if (progress.fractionInChapter.isFinite())
        progress.fractionInChapter else 0.0
    return (fraction.coerceIn(0.0, 1.0) * pages).toInt()
        .coerceIn(0, pages - 1)
}
