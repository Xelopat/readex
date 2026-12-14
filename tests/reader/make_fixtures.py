"""Generate the reproducible Android reader smoke-test collection."""

import argparse
from pathlib import Path
import struct
import zlib
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile, ZipInfo


CHAPTERS = 3
PARAGRAPHS = 40


def paragraphs(format_name, chapter, count):
    for number in range(1, count + 1):
        yield (
            f"{format_name} checkpoint {chapter}-{number:02d}. "
            "The path follows the river until the trees open onto a meadow. "
            "There is enough text here to test line wrapping, larger type, and resuming after reflow."
        )


def fb2(chapters, count):
    sections = "".join(
        f"<section><title><p>FB2 chapter {chapter}</p></title>"
        + "".join(f"<p>{text}</p>" for text in paragraphs("FB2", chapter, count))
        + "</section>"
        for chapter in range(1, chapters + 1)
    )
    return (
        '<?xml version="1.0" encoding="UTF-8"?>'
        '<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">'
        "<description><title-info><genre>other</genre>"
        "<author><nickname>Fixture</nickname></author>"
        "<book-title>QA Long FB2</book-title><lang>en</lang>"
        f"</title-info></description><body>{sections}</body></FictionBook>"
    ).encode()


def png(width, height, rows):
    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))

    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    pixels = b"".join(b"\0" + row for row in rows)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(pixels)) + chunk(b"IEND", b"")


def illustration(scale):
    width, height = 240 * scale, 110 * scale
    colors = [(22, 126, 141), (217, 115, 46), (108, 76, 158)]
    row = b"".join(bytes(color) * (width // len(colors)) for color in colors)
    return png(width, height, [row] * height)


def xhtml(title, body):
    return (
        '<?xml version="1.0" encoding="UTF-8"?>'
        '<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="en">'
        f"<head><title>{title}</title></head><body>{body}</body></html>"
    )


def zip_entry(archive, path, value, method=ZIP_DEFLATED):
    # A fixed timestamp keeps the archive and book identity reproducible.
    archive.writestr(ZipInfo(path), value, compress_type=method)


def epub(path, chapters, count, scale):
    container = """<?xml version="1.0"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="Book/package.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>"""
    manifest = "".join(
        f'<item id="c{number}" href="chapter{number}.xhtml" media-type="application/xhtml+xml"/>'
        for number in range(1, chapters + 1)
    )
    spine = "".join(f'<itemref idref="c{number}"/>' for number in range(1, chapters + 1))
    package = f"""<?xml version="1.0"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="book-id">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:identifier id="book-id">urn:readex:qa-illustrated-epub</dc:identifier>
    <dc:title>QA Illustrated EPUB</dc:title><dc:language>en</dc:language>
    <meta property="dcterms:modified">2026-01-01T00:00:00Z</meta>
  </metadata>
  <manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
    <item id="art" href="colors.png" media-type="image/png"/>{manifest}</manifest>
  <spine>{spine}</spine>
</package>"""
    links = "".join(
        f'<li><a href="chapter{number}.xhtml">EPUB chapter {number}</a></li>'
        for number in range(1, chapters + 1)
    )
    figure = (
        '<figure><img src="colors.png" alt="Teal, orange and purple bands"/>'
        "<figcaption>Illustration caption: teal, orange and purple.</figcaption></figure>"
        '<p><a id="note-link" href="#note-one" epub:type="noteref">Footnote 1</a></p>'
    )
    footnote = (
        '<aside id="note-one" epub:type="footnote"><p>QA footnote text. '
        '<a href="#note-link">Back to reference</a></p></aside>'
    )
    with ZipFile(path, "w") as archive:
        zip_entry(archive, "mimetype", "application/epub+zip", ZIP_STORED)
        zip_entry(archive, "META-INF/container.xml", container)
        zip_entry(archive, "Book/package.opf", package)
        zip_entry(archive, "Book/nav.xhtml", xhtml("Contents", f'<nav epub:type="toc"><ol>{links}</ol></nav>'))
        zip_entry(archive, "Book/colors.png", illustration(scale))
        for number in range(1, chapters + 1):
            title = f"EPUB chapter {number}"
            text = "".join(f"<p>{item}</p>" for item in paragraphs("EPUB", number, count))
            contents = f"<h1>{title}</h1>" + (figure + text + footnote if number == 1 else text)
            zip_entry(archive, f"Book/chapter{number}.xhtml", xhtml(title, contents))


def scanned_page(number, width, height, scale):
    rows = bytearray([247] * width * height)
    gray = 31

    def rectangle(x, y, w, h):
        x, y, w, h = x * scale, y * scale, w * scale, h * scale
        for row in range(y, y + h):
            start = row * width + x
            rows[start : start + w] = bytes([gray]) * w

    rectangle(30, 30, 260, 5)
    for mark in range(number):
        rectangle(30 + mark * 45, 50, 24, 24)
    for line in range(12):
        rectangle(30, 110 + line * 20, 256 - (line * 59 % 73), 3)
    return bytes(rows)


def scan_pdf(path, count, scale):
    page_width, page_height = 320, 420
    width, height = page_width * scale, page_height * scale

    def stream(dictionary, contents):
        return dictionary + f" /Length {len(contents)} >>\nstream\n".encode() + contents + b"\nendstream"

    pages = range(3, 3 * count + 1, 3)
    children = " ".join(f"{page} 0 R" for page in pages)
    objects = [b"<< /Type /Catalog /Pages 2 0 R >>", f"<< /Type /Pages /Kids [{children}] /Count {count} >>".encode()]
    for number, page in enumerate(pages, 1):
        objects.append(
            (f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {page_width} {page_height}] "
             f"/Resources << /XObject << /Scan {page + 1} 0 R >> >> /Contents {page + 2} 0 R >>").encode()
        )
        dictionary = (
            f"<< /Type /XObject /Subtype /Image /Width {width} /Height {height} "
            "/ColorSpace /DeviceGray /BitsPerComponent 8 /Filter /FlateDecode"
        ).encode()
        markers = 2 if number == count else 1
        objects.append(stream(dictionary, zlib.compress(scanned_page(markers, width, height, scale))))
        objects.append(stream(b"<<", f"q {page_width} 0 0 {page_height} 0 0 cm /Scan Do Q".encode()))
    pdf = bytearray(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
    offsets = []
    for number, obj in enumerate(objects, 1):
        offsets.append(len(pdf))
        pdf += f"{number} 0 obj\n".encode() + obj + b"\nendobj\n"
    xref = len(pdf)
    pdf += f"xref\n0 {len(offsets) + 1}\n0000000000 65535 f \n".encode()
    pdf += b"".join(f"{offset:010d} 00000 n \n".encode() for offset in offsets)
    pdf += f"trailer\n<< /Size {len(offsets) + 1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode()
    path.write_bytes(pdf)


def library(output):
    """Two trilogies, three standalone books, one duplicate and scanner edge cases."""
    for i, title in enumerate(("Azure", "Birch", "Cedar", "Dawn", "Estuary", "Ferry", "Glass", "Hill", "Ivy")):
        series = "River" if i < 3 else "Forest" if i < 6 else ""
        sequence = f'<sequence name="{series}" number="{i % 3 + 1}"/>' if series else ""
        body = "<p>One two three four five six seven eight nine ten. A paragraph of text for the reading test.</p>" * 90
        data = (
            '<?xml version="1.0" encoding="UTF-8"?><FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">'
            '<description><title-info><author><first-name>Test</first-name><last-name>Author</last-name></author>'
            f'<book-title>{title}</book-title>{sequence}</title-info></description>'
            f'<body><section>{body}</section></body></FictionBook>'
        ).encode()
        (output / f"{title}.fb2").write_bytes(data)
        if i == 0:
            (output / "Azure-copy.fb2").write_bytes(data)
    (output / "Empty.fb2").write_bytes(b"")
    (output / "Broken.zip").write_bytes(b"bad archive")
    with ZipFile(output / "Other.zip", "w") as archive:
        zip_entry(archive, "metadata.json", b"{}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="directory for generated test books")
    parser.add_argument("--stress", action="store_true", help="generate longer books and a high-resolution scan")
    parser.add_argument("--library", action="store_true", help="generate only the library and scanner fixtures")
    args = parser.parse_args()
    output = args.directory
    output.mkdir(parents=True, exist_ok=True)
    if args.library:
        library(output)
        return
    chapters, count, image_scale, pdf_pages = (32, 180, 8, 24) if args.stress else (CHAPTERS, PARAGRAPHS, 1, 2)
    standalone_fb2 = fb2(chapters, count)
    (output / "QA-Long.fb2").write_bytes(standalone_fb2)
    epub_file = output / "QA-Illustrated.epub"
    epub(epub_file, chapters, count, image_scale)
    scan_pdf(output / "QA-Scan.pdf", pdf_pages, image_scale)
    with ZipFile(output / "QA-Two-Books.zip", "w") as archive:
        zip_entry(archive, "nested/QA-Long.fb2", standalone_fb2)
        zip_entry(archive, "QA-Illustrated.epub", epub_file.read_bytes())


if __name__ == "__main__":
    main()
