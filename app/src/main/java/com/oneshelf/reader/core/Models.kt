package com.oneshelf.reader.core

enum class BookKind { EBOOK, AUDIOBOOK, EXTERNAL }
data class Chapter(val title:String="", val text:String="", val wordCount:Int=text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }, val audioStartMs:Long=0, val audioEndMs:Long=0, val audioFile:String="")
data class Book(val id:String, val title:String, val author:String, val kind:BookKind, val sourceUri:String, val coverPath:String?=null, val chapters:List<Chapter> = emptyList(), val durationMs:Long=0, val pageCount:Int=0, val externalService:ExternalService?=null, val addedAt:Long=0)
data class Progress(val chapterIndex:Int=0,val fractionInChapter:Double=0.0,val audioPositionMs:Long=0,val page:Int=0,val updatedAt:Long=0)
data class Bookmark(val bookId:String,val label:String,val progress:Progress)
data class ReaderSettings(val theme:String="light",val paged:Boolean=true,val animation:String="none",val fontSizeSp:Float=18f,val lineSpacing:Float=1.4f,val marginDp:Int=24,val fontChoice:String="serif")
data class PlayerSettings(val speed:Float=1f,val skipBackSec:Int=15,val skipForwardSec:Int=30)
data class Pairing(val ebookId:String,val audiobookId:String,val syncOffsetFraction:Double=0.0,val pinnedAnchors:List<PinnedAnchor> = emptyList())
data class PinnedAnchor(val audioMs:Long,val chapterIndex:Int,val fraction:Double)
data class LibraryState(val books:List<Book> = emptyList(),val progress:Map<String,Progress> = emptyMap(),val bookmarks:List<Bookmark> = emptyList(),val pairings:List<Pairing> = emptyList(),val readerSettings:ReaderSettings=ReaderSettings(),val playerSettings:Map<String,PlayerSettings> = emptyMap(),val voiceChoice:String="",val externalEntries:List<Book> = emptyList(),val shelfSort:String="recent",val lastOpenedBookId:String="")
enum class ShelfSort { RECENT, TITLE, AUTHOR }
fun shelfSortFrom(value:String):ShelfSort=when(value.lowercase()){"title"->ShelfSort.TITLE;"author"->ShelfSort.AUTHOR;else->ShelfSort.RECENT}
enum class ShelfFilter { ALL, EBOOKS, AUDIOBOOKS, EXTERNAL }
enum class MatchStrength { STRONG, WEAK, NONE }
enum class ExternalService(val packageName:String,val displayName:String) { NOOK("bn.ereader","Nook"), KINDLE("com.amazon.kindle","Kindle"), AUDIBLE("com.audible.application","Audible"), LIBBY("com.overdrive.mobile.android.libby","Libby"), ARCHIVE("","Internet Archive") }
