package com.oneshelf.reader.core.sources

import org.junit.Assert.*
import org.junit.Test

/**
 * Slice 2 core tests. Fixtures are inline, recorded-style responses shaped
 * like each service's real output; no live network in tests. The same
 * samples live in testdata/fixtures/ for the UI/screenshot slice.
 */
class SourcesTest {

    // -- Source list -------------------------------------------------------

    @Test fun defaultSourcesAreTheSevenLegalBuiltIns() {
        val sources = defaultBookSources()
        assertEquals(7, sources.size)
        assertEquals(
            listOf("gutenberg", "standard-ebooks", "librivox", "open-library",
                "wikisource", "feedbooks", "unglue-it"),
            sources.map { it.builtinKey },
        )
        assertTrue(sources.all { it.kind == SourceKind.BUILTIN && it.enabled })
        assertTrue(sources.all { it.url.startsWith("https://") })
        assertEquals((0..6).toList(), sources.map { it.order })
        assertEquals(sources.size, sources.map { it.id }.toSet().size)
        assertEquals(sources, sources.enabledSources())
    }

    @Test fun toggleAndSetEnabled() {
        val sources = defaultBookSources()
        val off = toggleSource(sources, "builtin-librivox")
        assertFalse(off.first { it.builtinKey == "librivox" }.enabled)
        assertEquals(6, off.enabledSources().size)
        assertTrue(toggleSource(off, "builtin-librivox")
            .first { it.builtinKey == "librivox" }.enabled)
        assertFalse(setSourceEnabled(sources, "builtin-feedbooks", false)
            .first { it.builtinKey == "feedbooks" }.enabled)
        // Unknown id changes nothing.
        assertEquals(sources, toggleSource(sources, "no-such-id"))
    }

    @Test fun reorderMoveUpDownAndClamp() {
        val sources = defaultBookSources()
        val moved = moveSource(sources, "builtin-unglue-it", -1)
        assertEquals("unglue-it", moved.sortedSources()[5].builtinKey)
        assertEquals("feedbooks", moved.sortedSources()[6].builtinKey)
        assertEquals((0..6).toList(), moved.sortedSources().map { it.order })

        val toFront = moveSourceTo(sources, "builtin-open-library", 0)
        assertEquals("open-library", toFront.sortedSources().first().builtinKey)
        assertEquals("gutenberg", toFront.sortedSources()[1].builtinKey)

        // Out-of-range targets clamp instead of crashing or dropping entries.
        val clamped = moveSourceTo(sources, "builtin-gutenberg", 999)
        assertEquals("gutenberg", clamped.sortedSources().last().builtinKey)
        assertEquals(7, clamped.size)
        assertEquals(sources, moveSource(sources, "no-such-id", 1))
    }

    @Test fun addRemoveAndCustomIds() {
        var sources = defaultBookSources()
        val opds = newCustomSource(sources, "My Library!", SourceKind.OPDS, "https://example.org/opds")
        assertEquals("custom-my-library", opds.id)
        assertNull(opds.builtinKey)
        sources = addSource(sources, opds)
        assertEquals(8, sources.size)
        assertEquals(7, sources.first { it.id == opds.id }.order)

        // Same id is never added twice; same name gets a fresh id.
        assertEquals(8, addSource(sources, opds).size)
        val second = newCustomSource(sources, "My Library!", SourceKind.RSS, "https://example.org/feed")
        assertEquals("custom-my-library-2", second.id)

        val removed = removeSource(sources, opds.id)
        assertEquals(7, removed.size)
        assertEquals((0..6).toList(), removed.sortedSources().map { it.order })
    }

    @Test fun searchUrlsOnlyForKnownBuiltIns() {
        val byKey = defaultBookSources().associateBy { it.builtinKey }
        assertEquals(
            "https://gutendex.com/books/?search=pride%20and%20prejudice",
            searchUrlFor(byKey.getValue("gutenberg"), "pride and prejudice"),
        )
        assertTrue(searchUrlFor(byKey.getValue("librivox"), "emma")!!.contains("title=emma"))
        assertTrue(searchUrlFor(byKey.getValue("open-library"), "emma")!!.contains("q=emma"))
        assertTrue(searchUrlFor(byKey.getValue("wikisource"), "emma")!!.contains("srsearch=emma"))
        // OPDS built-ins search through the catalog's own advertised template.
        assertNull(searchUrlFor(byKey.getValue("standard-ebooks"), "emma"))
        assertNull(searchUrlFor(byKey.getValue("feedbooks"), "emma"))
        assertNull(searchUrlFor(byKey.getValue("unglue-it"), "emma"))
        // Custom sources never get a made-up search template.
        val custom = newCustomSource(emptyList(), "Site", SourceKind.WEBSITE, "https://example.org")
        assertNull(searchUrlFor(custom, "emma"))
        assertNull(searchUrlFor(byKey.getValue("gutenberg"), "   "))
    }

    @Test fun expandSearchTemplateUsesCatalogTemplate() {
        assertEquals(
            "https://example.org/opds/search?q=pride%20and%20prejudice",
            expandOpdsSearchTemplate(
                "https://example.org/opds/search?q={searchTerms}", "pride and prejudice"),
        )
    }

    // -- Export / import ---------------------------------------------------

    @Test fun exportImportRoundTrip() {
        var sources = defaultBookSources()
        sources = toggleSource(sources, "builtin-feedbooks")
        sources = moveSourceTo(sources, "builtin-librivox", 0)
        sources = addSource(sources, newCustomSource(
            sources, "Quote \"and\" Ünïcode", SourceKind.OPDS, "https://example.org/opds?a=1&b=2"))
        sources = addSource(sources, newCustomSource(
            sources, "Saved Site", SourceKind.WEBSITE, "https://example.org/books"))

        val json = exportSourcesJson(sources)
        val restored = importSourcesJson(json)
        assertEquals(sources.sortedSources(), restored)
        // Exporting the restored list is stable.
        assertEquals(json, exportSourcesJson(restored))
    }

    @Test fun importToleratesBareArrayAndSkipsBadEntries() {
        val json = """
            [
              {"id":"a","name":"A Feed","kind":"RSS","url":"https://example.org/rss",
               "enabled":false,"order":5,"builtinKey":null,"extra":"ignored"},
              {"id":"b","name":"Missing URL","kind":"OPDS"},
              {"id":"c","name":"Bad Kind","kind":"TELEPATHY","url":"https://example.org"},
              {"id":"a","name":"Duplicate Id","kind":"RSS","url":"https://example.org/2"}
            ]
        """.trimIndent()
        val imported = importSourcesJson(json)
        assertEquals(1, imported.size)
        assertEquals("A Feed", imported[0].name)
        assertFalse(imported[0].enabled)
        assertEquals(0, imported[0].order)
    }

    @Test fun importRejectsNonJsonWithPlainMessage() {
        try {
            importSourcesJson("this is not json")
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("not a readable source list"))
        }
    }

    // -- OPDS --------------------------------------------------------------

    @Test fun opdsParsesBooksCoversSearchAndNext() {
        val feed = parseOpds(OPDS_FIXTURE, "Standard Ebooks", "https://standardebooks.org/feeds/opds")
        assertEquals("Standard Ebooks", feed.title)
        assertEquals(
            "https://standardebooks.org/feeds/opds/search?query={searchTerms}",
            feed.searchTemplate,
        )
        assertEquals("https://standardebooks.org/feeds/opds?page=2", feed.nextUrl)
        // The navigation entry (no acquisition link) is not a book.
        assertEquals(2, feed.results.size)

        val pride = feed.results[0]
        assertEquals("Pride and Prejudice", pride.title)
        assertEquals("Jane Austen", pride.author)
        // EPUB is preferred over the PDF also on offer.
        assertEquals("EPUB", pride.format)
        assertEquals(
            "https://standardebooks.org/ebooks/jane-austen/pride-and-prejudice/downloads/pride.epub",
            pride.downloadUrl,
        )
        assertFalse(pride.borrowOnly)
        assertEquals("https://standardebooks.org/covers/pride.jpg", pride.coverUrl)
        assertEquals("A comedy of manners & marriage.", pride.summary)
        assertEquals("Standard Ebooks", pride.sourceName)
    }

    @Test fun opdsBorrowOnlyWhenNoDownload() {
        val feed = parseOpds(OPDS_FIXTURE, "Standard Ebooks", "https://standardebooks.org/feeds/opds")
        val loan = feed.results[1]
        assertEquals("The Borrowed Book", loan.title)
        assertTrue("borrow link must never look like a download", loan.borrowOnly)
        assertEquals("https://library.example.org/borrow/123", loan.downloadUrl)
    }

    // -- RSS ---------------------------------------------------------------

    @Test fun rssParsesEnclosuresAndPageItems() {
        val results = parseRss(RSS_FIXTURE, "New Releases", "https://example.org/feed.xml")
        assertEquals(2, results.size)

        val audio = results[0]
        assertEquals("Chapter One & Counting", audio.title)
        assertEquals("Marina Vale", audio.author)
        assertEquals("MP3", audio.format)
        assertEquals("https://example.org/audio/chapter-one.mp3", audio.downloadUrl)
        assertFalse(audio.borrowOnly)
        assertEquals("The tide bell rings.", audio.summary)

        // No enclosure, link is a page: format stays empty, page is linked.
        val page = results[1]
        assertEquals("", page.format)
        assertEquals("https://example.org/books/winter-orchard", page.downloadUrl)
    }

    @Test fun parseFeedDispatchesOpdsAndRss() {
        assertEquals(2, parseFeed(OPDS_FIXTURE, "Catalog").size)
        assertEquals(2, parseFeed(RSS_FIXTURE, "Feed").size)
        assertTrue(parseFeed("<html><body>not a feed</body></html>", "Site").isEmpty())
    }

    // -- Gutendex ----------------------------------------------------------

    @Test fun gutendexParsesAndFlipsAuthor() {
        val results = parseGutendex(GUTENDEX_FIXTURE)
        // The entry with only an HTML format offers nothing shelveable.
        assertEquals(1, results.size)
        val pride = results[0]
        assertEquals("Pride and Prejudice", pride.title)
        assertEquals("Jane Austen", pride.author)
        assertEquals("EPUB", pride.format)
        assertEquals("https://www.gutenberg.org/ebooks/1342.epub.images", pride.downloadUrl)
        assertFalse(pride.borrowOnly)
        assertEquals("https://www.gutenberg.org/cache/epub/1342/pg1342.cover.medium.jpg", pride.coverUrl)
        assertEquals("Project Gutenberg", pride.sourceName)
    }

    // -- LibriVox ----------------------------------------------------------

    @Test fun librivoxParsesZipDownload() {
        val results = parseLibriVox(LIBRIVOX_FIXTURE)
        assertEquals(1, results.size)
        val emma = results[0]
        assertEquals("Emma", emma.title)
        assertEquals("Jane Austen", emma.author)
        assertEquals("MP3", emma.format)
        assertEquals("https://archive.org/download/emma_123/emma_123_mp3.zip", emma.downloadUrl)
        assertFalse(emma.borrowOnly)
        assertEquals("Emma Woodhouse, handsome, clever, and rich.", emma.summary)
        assertEquals("https://librivox.org/covers/emma.jpg", emma.coverUrl)
    }

    // -- Open Library ------------------------------------------------------

    @Test fun openLibraryBorrowOnlyLabelling() {
        val results = parseOpenLibrary(OPEN_LIBRARY_FIXTURE)
        // The no-ebook record is skipped: nothing to shelve or borrow.
        assertEquals(4, results.size)
        val byTitle = results.associateBy { it.title }

        val publicDomain = byTitle.getValue("Pride and Prejudice")
        assertFalse(publicDomain.borrowOnly)
        assertEquals("EPUB", publicDomain.format)
        assertEquals(
            "https://archive.org/download/prideprejudice00aust/prideprejudice00aust.epub",
            publicDomain.downloadUrl,
        )
        assertEquals("Jane Austen", publicDomain.author)
        assertEquals("https://covers.openlibrary.org/b/id/8234567-M.jpg", publicDomain.coverUrl)

        val borrowable = byTitle.getValue("A Modern Novel")
        assertTrue("Open Library loan must be borrow-only", borrowable.borrowOnly)
        assertEquals("", borrowable.format)
        assertEquals("https://archive.org/details/modernnovel00auth", borrowable.downloadUrl)

        val printDisabled = byTitle.getValue("Restricted Text")
        assertTrue(printDisabled.borrowOnly)

        // Archive id but unknown access: never presented as a download.
        val unknown = byTitle.getValue("Mystery Access")
        assertTrue(unknown.borrowOnly)
        assertEquals("", unknown.format)
    }

    // -- Robustness --------------------------------------------------------

    @Test fun parsersReturnEmptyOnGarbage() {
        for (garbage in listOf("", "not xml or json", "{broken", "<feed><entry>", "[]")) {
            assertTrue(parseOpds(garbage, "X").results.isEmpty())
            assertTrue(parseRss(garbage, "X").isEmpty())
            assertTrue(parseGutendex(garbage).isEmpty())
            assertTrue(parseLibriVox(garbage).isEmpty())
            assertTrue(parseOpenLibrary(garbage).isEmpty())
        }
        // LibriVox error shape and empty result sets are empty, not crashes.
        assertTrue(parseLibriVox("""{"error":"No books found"}""").isEmpty())
        assertTrue(parseGutendex("""{"count":0,"results":[]}""").isEmpty())
        assertTrue(parseOpenLibrary("""{"numFound":0,"docs":[]}""").isEmpty())
    }

    // -- Fixtures (recorded-style; mirrored in testdata/fixtures/) ----------

    private companion object {
        val OPDS_FIXTURE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom" xmlns:opds="http://opds-spec.org/2010/catalog">
              <title>Standard Ebooks</title>
              <link rel="search" type="application/opensearchdescription+xml"
                    href="/feeds/opds/search?query={searchTerms}"/>
              <link rel="next" type="application/atom+xml;profile=opds-catalog;kind=acquisition"
                    href="/feeds/opds?page=2"/>
              <entry>
                <title>Pride and Prejudice</title>
                <author><name>Jane Austen</name></author>
                <summary>A comedy of manners &amp; marriage.</summary>
                <link rel="http://opds-spec.org/image" type="image/jpeg"
                      href="/covers/pride.jpg"/>
                <link rel="http://opds-spec.org/image/thumbnail" type="image/jpeg"
                      href="/covers/pride-thumb.jpg"/>
                <link rel="http://opds-spec.org/acquisition" type="application/pdf"
                      href="/ebooks/jane-austen/pride-and-prejudice/downloads/pride.pdf"/>
                <link rel="http://opds-spec.org/acquisition/open-access" type="application/epub+zip"
                      href="/ebooks/jane-austen/pride-and-prejudice/downloads/pride.epub"/>
              </entry>
              <entry>
                <title>The Borrowed Book</title>
                <author><name>Modern Author</name></author>
                <summary>Loan only.</summary>
                <link rel="http://opds-spec.org/acquisition/borrow" type="application/epub+zip"
                      href="https://library.example.org/borrow/123"/>
              </entry>
              <entry>
                <title>Browse by Author</title>
                <link rel="subsection" type="application/atom+xml;profile=opds-catalog;kind=navigation"
                      href="/feeds/opds/authors"/>
              </entry>
            </feed>
        """.trimIndent()

        val RSS_FIXTURE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:dc="http://purl.org/dc/elements/1.1/">
              <channel>
                <title>New Releases</title>
                <item>
                  <title>Chapter One &amp; Counting</title>
                  <dc:creator>Marina Vale</dc:creator>
                  <description><![CDATA[<p>The tide bell rings.</p>]]></description>
                  <link>https://example.org/books/clockwork-harbor</link>
                  <enclosure url="https://example.org/audio/chapter-one.mp3"
                             type="audio/mpeg" length="123456"/>
                </item>
                <item>
                  <title>Winter Orchard</title>
                  <author>tom@example.org (Tom Rey)</author>
                  <description>A quiet novel.</description>
                  <link>https://example.org/books/winter-orchard</link>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val GUTENDEX_FIXTURE = """
            {
              "count": 2,
              "next": null,
              "previous": null,
              "results": [
                {
                  "id": 1342,
                  "title": "Pride and Prejudice",
                  "authors": [{"name": "Austen, Jane", "birth_year": 1775, "death_year": 1817}],
                  "summaries": ["A comedy of manners."],
                  "formats": {
                    "text/html": "https://www.gutenberg.org/ebooks/1342.html.images",
                    "application/epub+zip": "https://www.gutenberg.org/ebooks/1342.epub.images",
                    "application/x-mobipocket-ebook": "https://www.gutenberg.org/ebooks/1342.kindle.images",
                    "text/plain; charset=utf-8": "https://www.gutenberg.org/ebooks/1342.txt.utf-8",
                    "image/jpeg": "https://www.gutenberg.org/cache/epub/1342/pg1342.cover.medium.jpg"
                  },
                  "download_count": 50000
                },
                {
                  "id": 99999,
                  "title": "Html Only",
                  "authors": [{"name": "Nobody, A."}],
                  "formats": {"text/html": "https://www.gutenberg.org/ebooks/99999.html.images"}
                }
              ]
            }
        """.trimIndent()

        val LIBRIVOX_FIXTURE = """
            {
              "books": [
                {
                  "id": "123",
                  "title": "Emma",
                  "description": "<p>Emma Woodhouse, handsome, clever, and rich.</p>",
                  "url_librivox": "https://librivox.org/emma-by-jane-austen/",
                  "url_zip_file": "https://archive.org/download/emma_123/emma_123_mp3.zip",
                  "coverart_jpg": "https://librivox.org/covers/emma.jpg",
                  "authors": [{"id": "1", "first_name": "Jane", "last_name": "Austen"}]
                }
              ]
            }
        """.trimIndent()

        val OPEN_LIBRARY_FIXTURE = """
            {
              "numFound": 5,
              "docs": [
                {
                  "key": "/works/OL66554W",
                  "title": "Pride and Prejudice",
                  "author_name": ["Jane Austen"],
                  "cover_i": 8234567,
                  "ia": ["prideprejudice00aust"],
                  "ebook_access": "public",
                  "first_sentence": ["It is a truth universally acknowledged."]
                },
                {
                  "key": "/works/OL123W",
                  "title": "A Modern Novel",
                  "author_name": ["Modern Author"],
                  "ia": ["modernnovel00auth"],
                  "ebook_access": "borrowable",
                  "lending_edition_s": "OL999M",
                  "lending_identifier_s": "modernnovel00auth"
                },
                {
                  "key": "/works/OL456W",
                  "title": "Restricted Text",
                  "author_name": ["Some Author"],
                  "ia": ["restricted00auth"],
                  "ebook_access": "printdisabled"
                },
                {
                  "key": "/works/OL789W",
                  "title": "Mystery Access",
                  "author_name": ["Unknown Author"],
                  "ia": ["mystery00auth"]
                },
                {
                  "key": "/works/OL000W",
                  "title": "Catalog Only",
                  "author_name": ["No Ebook"],
                  "ebook_access": "no_ebook"
                }
              ]
            }
        """.trimIndent()
    }
}
