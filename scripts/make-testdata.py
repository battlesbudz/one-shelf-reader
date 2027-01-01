#!/usr/bin/env python3
"""Generate synthetic test books: EPUB (3 chapters + cover), PDF, MP3 with
ID3 CHAP chapters, M4B with chapter markers. No real book content."""
import os, struct, subprocess, zipfile, zlib

ROOT = os.path.join(os.path.dirname(__file__), "..", "testdata")
os.makedirs(ROOT, exist_ok=True)

TITLE = "The Clockwork Harbor"
AUTHOR = "Marina Vale"
CHAPTERS = [
    ("Chapter One: The Tide Bell",
     "The tide bell rang before dawn, and every boat in the harbor answered. "
     "Mara counted the echoes the way her grandfather had taught her. "
     "Seven echoes meant fair weather. Eight meant a storm was hiding somewhere. "
     "She wrote the number in the harbor log and underlined it twice. "
     "The gulls settled on the clock tower and watched the water turn silver."),
    ("Chapter Two: Gears in the Fog",
     "Fog came in with the fishing fleet and swallowed the pier. "
     "Somewhere inside it, gears were turning that no one had wound. "
     "Mara followed the sound past the chandlery and the old customs house. "
     "Each step, the ticking grew steadier, like a heart remembering itself. "
     "She found the brass door beneath the stairs, warm as a held coin."),
    ("Chapter Three: The Harbor Keeps Time",
     "Behind the door, the harbor kept its own time in rows of turning wheels. "
     "Every ship that had ever left was written on a wheel in white paint. "
     "Mara found her grandfather's boat and rested her hand on its name. "
     "The bell above began to ring, and this time she rang it back. "
     "When the fog lifted, the whole town was standing on the pier, listening."),
]

def png_solid(w, h, rgb):
    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xffffffff)
    raw = b"".join(b"\x00" + bytes(rgb) * w for _ in range(h))
    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw))
            + chunk(b"IEND", b""))

# --- EPUB ---
epub_path = os.path.join(ROOT, "clockwork-harbor.epub")
with zipfile.ZipFile(epub_path, "w") as z:
    z.writestr("mimetype", "application/epub+zip", compress_type=zipfile.ZIP_STORED)
    z.writestr("META-INF/container.xml",
        '<?xml version="1.0"?><container version="1.0" '
        'xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>'
        '<rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>'
        '</rootfiles></container>')
    manifest = "".join(
        f'<item id="ch{i}" href="ch{i}.xhtml" media-type="application/xhtml+xml"/>'
        for i in range(len(CHAPTERS)))
    spine = "".join(f'<itemref idref="ch{i}"/>' for i in range(len(CHAPTERS)))
    z.writestr("OEBPS/content.opf",
        '<?xml version="1.0" encoding="utf-8"?>'
        '<package xmlns="http://www.idpf.org/2007/opf" unique-identifier="bookid" version="3.0">'
        '<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">'
        f'<dc:identifier id="bookid">urn:uuid:one-shelf-test-0001</dc:identifier>'
        f'<dc:title>{TITLE}</dc:title><dc:creator>{AUTHOR}</dc:creator>'
        '<dc:language>en</dc:language>'
        '<meta name="cover" content="cover-img"/></metadata>'
        f'<manifest>{manifest}'
        '<item id="cover-img" href="cover.png" media-type="image/png" properties="cover-image"/>'
        f'</manifest><spine>{spine}</spine></package>')
    for i, (ct, body) in enumerate(CHAPTERS):
        paras = "".join(f"<p>{s.strip()}.</p>" for s in body.split(". ") if s.strip())
        z.writestr(f"OEBPS/ch{i}.xhtml",
            '<?xml version="1.0" encoding="utf-8"?>'
            '<html xmlns="http://www.w3.org/1999/xhtml"><head>'
            f'<title>{ct}</title></head><body><h1>{ct}</h1>{paras}</body></html>')
    z.writestr("OEBPS/cover.png", png_solid(400, 600, (24, 78, 110)))

# --- second EPUB, different book (shelf variety + weak-match tests) ---
epub2 = os.path.join(ROOT, "winter-orchard.epub")
with zipfile.ZipFile(epub2, "w") as z:
    z.writestr("mimetype", "application/epub+zip", compress_type=zipfile.ZIP_STORED)
    z.writestr("META-INF/container.xml",
        '<?xml version="1.0"?><container version="1.0" '
        'xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>'
        '<rootfile full-path="content.opf" media-type="application/oebps-package+xml"/>'
        '</rootfiles></container>')
    z.writestr("content.opf",
        '<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0">'
        '<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">'
        '<dc:title>The Winter Orchard</dc:title><dc:creator>Tomás Rey</dc:creator>'
        '<dc:language>en</dc:language></metadata>'
        '<manifest><item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/></manifest>'
        '<spine><itemref idref="c1"/></spine></package>')
    z.writestr("c1.xhtml",
        '<html xmlns="http://www.w3.org/1999/xhtml"><body><h1>Chapter One</h1>'
        '<p>Snow came early to the orchard that year. The trees kept their '
        'last apples like small red lanterns against the white.</p></body></html>')

# --- PDF (minimal, 3 pages, real text) ---
def make_pdf(path):
    pages = [f"{TITLE}", "Chapter One: The Tide Bell",
             "The tide bell rang before dawn."]
    objs = []
    def obj(body): objs.append(body if isinstance(body, bytes) else body.encode())
    obj("<< /Type /Catalog /Pages 2 0 R >>")
    kids = " ".join(f"{3+i*2} 0 R" for i in range(len(pages)))
    obj(f"<< /Type /Pages /Kids [{kids}] /Count {len(pages)} >>")
    for i, text in enumerate(pages):
        content = f"BT /F1 20 Tf 72 720 Td ({text}) Tj ET"
        obj(f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] "
            f"/Contents {4+i*2} 0 R /Resources << /Font << /F1 << /Type /Font "
            f"/Subtype /Type1 /BaseFont /Helvetica >> >> >> >>")
        obj(f"<< /Length {len(content)} >>\nstream\n{content}\nendstream")
    info_id = len(objs) + 1
    obj(f"<< /Title ({TITLE}) /Author ({AUTHOR}) >>")
    out = bytearray(b"%PDF-1.4\n")
    offsets = []
    for i, body in enumerate(objs, 1):
        offsets.append(len(out))
        out += f"{i} 0 obj\n".encode() + body + b"\nendobj\n"
    xref = len(out)
    out += f"xref\n0 {len(objs)+1}\n0000000000 65535 f \n".encode()
    for off in offsets:
        out += f"{off:010d} 00000 n \n".encode()
    out += (f"trailer\n<< /Size {len(objs)+1} /Root 1 0 R /Info {info_id} 0 R >>\n"
            f"startxref\n{xref}\n%%EOF\n").encode()
    open(path, "wb").write(out)
make_pdf(os.path.join(ROOT, "clockwork-harbor.pdf"))

# --- audio: 90s tone MP3 + M4B, chapters at 0/30/60s ---
meta = os.path.join(ROOT, "_chapters.txt")
with open(meta, "w") as f:
    f.write(";FFMETADATA1\ntitle=The Clockwork Harbor\ndate=2026\n")
    for i, (ct, _) in enumerate(CHAPTERS):
        f.write(f"[CHAPTER]\nTIMEBASE=1/1000\nSTART={i*30000}\nEND={(i+1)*30000}\ntitle={ct}\n")

def run(cmd): subprocess.run(cmd, check=True, capture_output=True, text=True)

m4b = os.path.join(ROOT, "clockwork-harbor.m4b")
run(["ffmpeg", "-y", "-f", "lavfi", "-i", "sine=frequency=220:duration=90",
     "-i", meta, "-map_metadata", "1", "-c:a", "aac", "-b:a", "64k",
     "-metadata", f"title={TITLE}", "-metadata", f"artist={AUTHOR}", m4b])

mp3_raw = os.path.join(ROOT, "_tone.mp3")
run(["ffmpeg", "-y", "-f", "lavfi", "-i", "sine=frequency=330:duration=90",
     "-c:a", "libmp3lame", "-b:a", "64k", mp3_raw])

# prepend ID3v2.3 with TIT2/TPE1/CHAP frames
def frame(fid, payload):
    return fid.encode() + struct.pack(">I", len(payload)) + b"\x00\x00" + payload
def text_frame(fid, text):
    return frame(fid, b"\x03" + text.encode("utf-8"))
def chap_frame(idx, start_ms, end_ms, title):
    payload = f"ch{idx}".encode() + b"\x00" + struct.pack(">IIII", start_ms, end_ms, 0xFFFFFFFF, 0xFFFFFFFF)
    payload += text_frame("TIT2", title)
    return frame("CHAP", payload)
frames = text_frame("TIT2", TITLE) + text_frame("TPE1", AUTHOR)
for i, (ct, _) in enumerate(CHAPTERS):
    frames += chap_frame(i, i*30000, (i+1)*30000, ct)
size = len(frames)
syncsafe = bytes([(size >> 21) & 0x7f, (size >> 14) & 0x7f, (size >> 7) & 0x7f, size & 0x7f])
id3 = b"ID3\x03\x00\x00" + syncsafe + frames
mp3 = os.path.join(ROOT, "clockwork-harbor.mp3")
with open(mp3, "wb") as f:
    f.write(id3 + open(mp3_raw, "rb").read())
os.remove(mp3_raw); os.remove(meta)

for name in sorted(os.listdir(ROOT)):
    p = os.path.join(ROOT, name)
    print(name, os.path.getsize(p))
