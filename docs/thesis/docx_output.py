"""The Word version of the note: the same text as thesis.pdf, with the formatting of table 3.1 of the guidelines."""
import re
import subprocess
import tempfile
from pathlib import Path

from docx import Document
from docx.enum.text import WD_ALIGN_PARAGRAPH, WD_LINE_SPACING, WD_TAB_ALIGNMENT, WD_TAB_LEADER
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Cm, Pt, RGBColor

FONT = "Times New Roman"
BREAK = '\n\n```{=openxml}\n<w:p><w:r><w:br w:type="page"/></w:r></w:p>\n```\n\n'
TOC = "@@CONTENTS@@"
APPENDICES = "@@APPENDICES@@"
TITLE = [("ASTANA IT UNIVERSITY", 14, True, 0), ("School of Software Engineering", 14, False, 0),
         ("Alisher Medebayev, SE-2414", 14, False, 130), ("Aibyn Samat, SE-2415", 14, False, 0),
         ("Development of a Digital Legacy Platform with a Hybrid Activation Mechanism Based on Shamir's Secret Sharing",
          16, True, 45),
         ("Explanatory note of the diploma project", 14, False, 35), ("Working version, 26 December 2026", 14, False, 0),
         ("Supervisor: Sh. S. Tutkyshbayeva", 14, False, 80), ("Astana, 2027", 14, False, 170)]


def style_font(style, size, bold=None, italic=None):
    style.font.name, style.font.size = FONT, Pt(size)
    style.font.color.rgb = RGBColor(0, 0, 0)
    if bold is not None:
        style.font.bold = bold
    if italic is not None:
        style.font.italic = italic
    fonts = style.element.get_or_add_rPr().get_or_add_rFonts()
    for name in ("w:ascii", "w:hAnsi", "w:cs", "w:eastAsia"):
        fonts.set(qn(name), FONT)
    for name in ("w:asciiTheme", "w:hAnsiTheme", "w:cstheme", "w:eastAsiaTheme"):
        fonts.attrib.pop(qn(name), None)


def spacing(style, before=0, after=0, indent=0.0, align=None, keep=None):
    f = style.paragraph_format
    f.space_before, f.space_after, f.first_line_indent = Pt(before), Pt(after), Cm(indent)
    f.line_spacing_rule = WD_LINE_SPACING.SINGLE
    if align is not None:
        f.alignment = align
    if keep is not None:
        f.keep_with_next = keep


def reference(path):
    path.write_bytes(subprocess.run(["pandoc", "--print-default-data-file", "reference.docx"],
                                    capture_output=True, check=True).stdout)
    d = Document(path)
    s = d.sections[0]
    s.page_width, s.page_height = Cm(21), Cm(29.7)
    s.left_margin, s.right_margin, s.top_margin, s.bottom_margin = Cm(3), Cm(1.5), Cm(2), Cm(2)
    styles, just = d.styles, WD_ALIGN_PARAGRAPH.JUSTIFY
    style_font(styles["Normal"], 14)
    for name in ("Body Text", "First Paragraph"):
        style_font(styles[name], 14)
        spacing(styles[name], indent=1.25, align=just)
    style_font(styles["Compact"], 14)
    spacing(styles["Compact"], align=just)
    for level, (size, bold, italic, before, after) in enumerate(
            [(16, True, False, 0, 10), (14, True, False, 12, 6), (14, True, True, 10, 4), (14, False, True, 8, 3),
             (14, False, True, 8, 3)], 1):
        heading = next(x for x in styles if x.style_id == f"Heading{level}")
        style_font(heading, size, bold, italic)
        spacing(heading, before, after, keep=True,
                align=WD_ALIGN_PARAGRAPH.CENTER if level == 1 else WD_ALIGN_PARAGRAPH.LEFT)
    for name in ("Image Caption", "Table Caption", "Captioned Figure"):
        style_font(styles[name], 14, italic=False)
    spacing(styles["Captioned Figure"], before=6, align=WD_ALIGN_PARAGRAPH.CENTER, keep=True)
    spacing(styles["Image Caption"], 2, 10, align=WD_ALIGN_PARAGRAPH.CENTER)
    spacing(styles["Table Caption"], 8, 4, align=WD_ALIGN_PARAGRAPH.LEFT, keep=True)
    d.save(path)


def element(name, **attributes):
    e = OxmlElement(name)
    for key, value in attributes.items():
        e.set(qn("w:" + key), str(value))
    return e


def field(paragraph, code, text="1"):
    for kind in ("begin", None, "separate", "text", "end"):
        run = paragraph.add_run()
        if kind is None:
            node = element("w:instrText")
            node.set(qn("xml:space"), "preserve")
            node.text = code
            run._r.append(node)
        elif kind == "text":
            run.text = text
        else:
            run._r.append(element("w:fldChar", fldCharType=kind))


def table(t, size):
    p = t._tbl.tblPr
    for old in p.findall(qn("w:tblBorders")):
        p.remove(old)
    borders = element("w:tblBorders")
    for side in ("top", "left", "bottom", "right", "insideH", "insideV"):
        borders.append(element(f"w:{side}", val="single", sz=4, space=0, color="808080"))
    layout = p.find(qn("w:tblLayout"))
    if layout is None:
        layout = element("w:tblLayout")
        p.append(layout)
    layout.set(qn("w:type"), "fixed")
    layout.addprevious(borders)
    total = 9354                                                        # 16.5 cm
    grid = t._tbl.tblGrid.findall(qn("w:gridCol"))
    widths = [int(g.get(qn("w:w"), 1)) for g in grid]
    widths = [round(w * total / sum(widths)) for w in widths]
    for g, w in zip(grid, widths):
        g.set(qn("w:w"), str(w))
    w = p.find(qn("w:tblW"))
    if w is not None:
        w.set(qn("w:type"), "dxa")
        w.set(qn("w:w"), str(total))
    for i, row in enumerate(t._tbl.tr_lst):
        props = row.get_or_add_trPr()
        if props.find(qn("w:cantSplit")) is None:
            props.insert(0, element("w:cantSplit"))
        for cell, value in zip(row.tc_lst, widths):
            tcpr = cell.get_or_add_tcPr()
            tcw = tcpr.find(qn("w:tcW"))
            if tcw is None:
                tcw = element("w:tcW")
                tcpr.insert(0, tcw)
            tcw.set(qn("w:w"), str(value))
            tcw.set(qn("w:type"), "dxa")
            for para in cell.p_lst:
                ppr = para.get_or_add_pPr()
                for tag in ("w:ind", "w:jc", "w:spacing"):
                    for old in ppr.findall(qn(tag)):
                        ppr.remove(old)
                ppr.get_or_add_spacing().set(qn("w:before"), "20")
                ppr.get_or_add_spacing().set(qn("w:after"), "20")
                ind = ppr.get_or_add_ind()
                ind.set(qn("w:firstLine"), "0")
                ppr.get_or_add_jc().set(qn("w:val"), "left")
                for run in para.iter(qn("w:r")):
                    rpr = run.get_or_add_rPr()
                    rpr.get_or_add_sz().set(qn("w:val"), str(size * 2))
                    if i == 0 and rpr.find(qn("w:b")) is None:
                        rpr._add_b()


def contents(doc, anchor, pages):
    """The table of contents as a field with ready entries, so it is complete before Word updates it."""
    entries, appendix = [], False
    for p in doc.paragraphs:
        if p.style.name in ("Heading 1", "Heading 2"):
            level = int(p.style.name[-1])
            appendix = appendix or p.text.startswith("Appendix ")
            if level == 1 or not appendix:
                entries.append((level, p.text))
    before = anchor
    for i, (level, text) in enumerate(entries):
        p = before.insert_paragraph_before("", style="Normal")
        f = p.paragraph_format
        f.left_indent, f.first_line_indent, f.space_after = Cm(0.8 * (level - 1)), Cm(0), Pt(2)
        f.tab_stops.add_tab_stop(Cm(16.5), WD_TAB_ALIGNMENT.RIGHT, WD_TAB_LEADER.DOTS)
        if i == 0:
            for kind in ("begin", None, "separate"):
                run = p.add_run()
                if kind:
                    run._r.append(element("w:fldChar", fldCharType=kind))
                else:
                    node = element("w:instrText")
                    node.set(qn("xml:space"), "preserve")
                    node.text = ' TOC \\o "1-2" \\h \\z \\u '
                    run._r.append(node)
        p.add_run(f"{text}\t{pages.get(text, '')}").bold = level == 1
    anchor.text = ""
    anchor.add_run()._r.append(element("w:fldChar", fldCharType="end"))


def finish(source, target, pages):
    doc = Document(source)
    paragraphs = doc.paragraphs
    first = paragraphs[0]
    for text, size, bold, before in TITLE:
        p = first.insert_paragraph_before("", style="Normal")
        run = p.add_run(text)
        run.font.size, run.bold = Pt(size), bold
        p.paragraph_format.space_before = Pt(before)
        p.alignment = WD_ALIGN_PARAGRAPH.RIGHT if text.startswith("Supervisor") else WD_ALIGN_PARAGRAPH.CENTER
    first.paragraph_format.page_break_before = True

    # The size of the text in the tables: 12 pt in the main part, 8 pt in the appendices.
    small = False
    for node in list(doc.element.body):
        if node.tag == qn("w:p") and APPENDICES in "".join(node.itertext()):
            small = True
            doc.element.body.remove(node)
        elif node.tag == qn("w:tbl"):
            table(_table(node, doc), 8 if small else 12)
        elif small and node.tag == qn("w:p"):
            style = node.pPr.pStyle.get(qn("w:val")) if node.pPr is not None and node.pPr.pStyle is not None else ""
            points = 9 if style == "SourceCode" else 12
            if not style.startswith("Heading1"):
                for run in node.iter(qn("w:r")):
                    run.get_or_add_rPr().get_or_add_sz().set(qn("w:val"), str(points * 2))
    for p in doc.paragraphs:                                             # lists: single spacing, no first line
        if p._p.pPr is not None and p._p.pPr.numPr is not None:
            p.paragraph_format.space_after = Pt(0)
            p.paragraph_format.space_before = Pt(0)
            p.paragraph_format.left_indent = p.paragraph_format.left_indent or Cm(1.25)
            p.paragraph_format.first_line_indent = Cm(-0.6)
    names = [n for n in ("Verbatim Char", "Source Code") if n in [s.name for s in doc.styles]]
    for n in names:
        doc.styles[n].font.name = "Courier New"
        if n == "Verbatim Char":
            doc.styles[n].font.size = Pt(11)
    if "Hyperlink" in [s.name for s in doc.styles]:
        doc.styles["Hyperlink"].font.color.rgb = RGBColor(0, 0, 0)
    after = None
    for node in doc.element.body:                                       # a gap between a table and the text below it
        if node.tag == qn("w:p") and after is not None:
            node.get_or_add_pPr().get_or_add_spacing().set(qn("w:before"), "200")
        after = node if node.tag == qn("w:tbl") else None
    references = False
    for p in doc.paragraphs:                                            # long addresses: no justified lines
        if p.style.name == "Heading 1":
            references = p.text == "References"
        elif references or "http" in p.text:
            p.alignment = WD_ALIGN_PARAGRAPH.LEFT
        if p.text == "Contents":
            p.alignment, p.paragraph_format.first_line_indent = WD_ALIGN_PARAGRAPH.CENTER, Cm(0)
    limit = Cm(21)
    for shape in doc.inline_shapes:
        if shape.height > limit:
            shape.width, shape.height = int(shape.width * limit / shape.height), int(limit)

    anchor = next(p for p in doc.paragraphs if p.text == TOC)
    contents(doc, anchor, pages)
    section = doc.sections[0]
    section.different_first_page_header_footer = True
    footer = section.footer.paragraphs[0]
    footer.alignment = WD_ALIGN_PARAGRAPH.CENTER
    field(footer, " PAGE ")
    # pandoc and python-docx leave some elements out of the order of the standard.
    order = ["tblStyle", "tblpPr", "tblOverlap", "bidiVisual", "tblStyleRowBandSize", "tblStyleColBandSize", "tblW", "jc",
             "tblCellSpacing", "tblInd", "tblBorders", "shd", "tblLayout", "tblCellMar", "tblLook", "tblCaption",
             "tblDescription"]
    for props in doc.element.body.iter(qn("w:tblPr")):
        props[:] = sorted(props, key=lambda e: order.index(e.tag.split("}")[1]))
    for props in doc.element.body.iter(qn("w:pPr")):
        style = props.find(qn("w:pStyle"))
        if style is not None:
            props.insert(0, style)
    margins = section._sectPr.find(qn("w:pgMar"))
    for name, value in (("header", 709), ("footer", 567), ("gutter", 0)):
        margins.set(qn("w:" + name), str(value))
    doc.core_properties.title = "Digital Legacy Platform: explanatory note"
    doc.core_properties.author = "Alisher Medebayev, Aibyn Samat"
    doc.save(target)


def _table(node, doc):
    from docx.table import Table
    return Table(node, doc)


def render(path, folder):
    subprocess.run(["soffice", "--headless", "--convert-to", "pdf", "--outdir", str(folder), str(path)],
                   capture_output=True, check=True)
    return folder / (path.stem + ".pdf")


def find_pages(pdf, headings):
    text = subprocess.run(["pdftotext", "-layout", str(pdf), "-"], capture_output=True, text=True, check=True,
                          encoding="utf-8").stdout.split("\f")
    flat = [re.sub(r"\s+", " ", page) for page in text]
    start = next(i for i, page in enumerate(flat) if "Introduction People keep" in page)
    pages, at = {}, 1
    for h in headings:
        front = h.split()[0] in ("Аңдатпа", "Аннотация", "Abstract")
        for i in range(1 if front else max(at, start), len(flat)):
            if h in flat[i]:
                pages[h] = i + 1
                at = at if front else i
                break
    return pages


def write(front, body, back, pandoc, target, zwsp):
    text = BREAK.join(front) + BREAK + "**Contents**\n\n" + TOC + BREAK + BREAK.join(body) + "\n\n" + APPENDICES + BREAK \
        + BREAK.join(back)
    with tempfile.TemporaryDirectory(dir=target.parent) as name:
        folder = Path(name)
        reference(folder / "reference.docx")
        pandoc(["--to", "docx", "--no-highlight", "--reference-doc", str(folder / "reference.docx"), "--output",
                str(folder / "raw.docx")], text)
        finish(folder / "raw.docx", target, {})
        headings = [p.text for p in Document(target).paragraphs if p.style.name in ("Heading 1", "Heading 2")]
        for _ in range(2):
            finish(folder / "raw.docx", target, find_pages(render(target, folder), headings))
        pdf = render(target, folder)
        count = subprocess.run(["pdfinfo", str(pdf)], capture_output=True, text=True).stdout
        print("Word version, pages:", re.search(r"Pages:\s+(\d+)", count)[1])
