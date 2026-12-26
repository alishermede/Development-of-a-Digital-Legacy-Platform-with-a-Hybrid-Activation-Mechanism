#!/usr/bin/env python3
"""Builds the explanatory note from the separate files: python3 docs/thesis/build.py

Reads the chapters in this folder and the documents in docs/, writes thesis.tex, thesis.pdf and thesis.docx.
Needs pandoc 3, XeLaTeX and python-docx. Edit the separate files, never the results.
"""
import shutil
import re
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
DOCS = HERE.parent
ROOT = DOCS.parent
OUT = HERE / "out"
MAIN = ["01-introduction.md", "02-analytical-review.md", "03-methodology-and-design.md", "04-implementation.md",
        "05-evaluation.md", "06-conclusion.md"]
# The statement on the use of AI tools (section 3.2 of the guidelines) is written by the authors. Put it into this
# file: it is then placed after the conclusion.
AI_USE = "07-ai-use.md"
WARNINGS = []


def read(path):
    return path.read_text(encoding="utf-8").replace("\r\n", "\n")


# ---------------------------------------------------------------- appendices

def section(text, start, end=None):
    """The part of a document from the heading that starts with `start` up to the one that starts with `end`."""
    i = re.search(rf"^#+ {re.escape(start)}", text, re.M)
    if not i:
        sys.exit(f"No heading {start!r}")
    j = re.search(rf"^#+ {re.escape(end)}", text[i.end():], re.M) if end else None
    return text[i.start():i.end() + j.start()] if j else text[i.start():]


def listing(path, start, end):
    text = read(ROOT / path)
    i = text.index(start)
    return text[i:text.index(end, i) + len(end)]


def appendices():
    a = []

    def add(title, *parts):
        a.append((title, parts))

    d = lambda name: (DOCS / name, read(DOCS / name))
    lit = d("03-literature-review.md")
    arch = d("07-architecture.md")
    add("Analysis of the literature", (lit[0], section(lit[1], "3.4 Analysis table", "References")),
        (lit[0], section(lit[1], "References")))
    add("Comparison of existing systems", d("04-existing-systems.md"))
    add("Comparison of technologies", d("05-technology-comparison.md"))
    add("Requirements specification", d("06-requirements.md"))
    add("Further scenarios and backend modules",
        (arch[0], section(arch[1], "7.7.3 Cancellation", "7.8 Database schema")),
        (arch[0], section(arch[1], "Backend implementation (DIP-36)", "7.4 Trust boundaries")))
    add("Threat model", d("14-threat-model.md"))
    add("Verification and evaluation plan", d("09-verification-plan.md"))
    add("Legal analysis", d("12-legal-analysis.md"))
    add("Interviews with potential users", d("02-relevance-evidence/README.md"))
    add("Quality attributes", d("15-quality-attributes.md"))
    add("Protocols of the experiments", d("verification/dip54/report-path.md"), d("verification/dip54/results.md"),
        d("verification/dip32/h1-summary.md"), d("verification/dip30/tla-activation.md"),
        d("verification/dip29/device-benchmark-report.md"), d("verification/load-and-recovery.md"))
    engine = "src/backend/src/main/java/kz/dlp/activation/ActivationEngine.java"
    sharing = "src/crypto-core/src/capsule.ts"
    add("Listings", (HERE / "x", "\n".join([
        "### Report of a trusted person (backend, `ActivationEngine.report`)", "", "```java",
        listing(engine, "    public void report(UUID ownerId", "\n    }\n").rstrip(), "```", "",
        "### End of a report without a confirmation (backend, `ActivationEngine.reportExpired`)", "", "```java",
        listing(engine, "    private void reportExpired(", "\n    }\n").rstrip(), "```", "",
        "### Restoring and checking the key of a released capsule (cryptographic core, `capsule.ts`)", "", "```ts",
        listing(sharing, "export async function openShares", "\n}\n").rstrip(), "```", ""])))
    add("Instructions", (HERE / "user-guide.md", read(HERE / "user-guide.md")),
        (ROOT / "scripts/README.md", read(ROOT / "scripts/README.md")))
    add("Reliability of notifications", d("13-notification-reliability.md"))
    add("Prototype and API", d("08-prototype.md"))
    add("Project management", d("10-project-management.md"))
    add("Feedback of the supervisor", d("11-supervisor-feedback.md"))
    return a


def outside_code(text, change):
    parts = re.split(r"(^```.*?^```[ \t]*$)", text, flags=re.M | re.S)
    return "".join(p if i % 2 else change(p) for i, p in enumerate(parts))


def adapt(path, text, letter, state):
    """A document of the repository as a part of an appendix: headings one level down, links to files as text."""
    text = re.sub(r"^```mermaid.*?^```[ \t]*$", "*(The diagram is in the document in the repository.)*", text,
                  flags=re.M | re.S)

    def change(part):
        def heading(m):
            level, title = len(m[1]), re.sub(r"^\d+(\.\d+)*\.?\s+", "", m[2])
            return f"{'#' * min(level + 1, 5)} {title}"

        part = re.sub(r"^(#+) (.*)$", heading, part, flags=re.M)

        def image(m):
            state["fig"] += 1
            file = (path.parent / m[2]).resolve()
            return f"\n\n![Figure {letter}.{state['fig']} – {m[1]}]({file})" + "{width=80%}\n\n"

        part = re.sub(r"!\[([^\]]*)\]\(([^)]+)\)", image, part)
        part = re.sub(r"(?<!\!)\[([^\]]+)\]\((?!https?:)[^)]*\)", r"\1", part)      # links inside the repository
        return part.replace("<br>", " ")

    return outside_code(text, change)


# ---------------------------------------------------------------- main text

def references():
    entries = dict(re.findall(r"^- (\w+): (.*)$", read(HERE / "references.md"), re.M))
    return entries


def cite(text, entries, order):
    def one(m):
        numbers = []
        for key in re.findall(r"@(\w+)", m[0]):
            if key not in entries:
                sys.exit(f"Unknown source {key}")
            if key not in order:
                order.append(key)
            numbers.append(order.index(key) + 1)
        return "\\[" + "], [".join(str(n) for n in sorted(numbers)).replace("], [", "\\], \\[") + "\\]"

    return re.sub(r"\[@\w+(?:; @\w+)*\]", one, text)


def number(texts):
    """Numbers of figures and tables by chapter, and the references to them."""
    labels = {}
    for chapter, text in enumerate(texts):
        for kind in ("fig", "tbl"):
            for i, key in enumerate(re.findall(rf"\{{#{kind}:(\w+)", text), 1):
                labels[f"{kind}:{key}"] = f"{chapter}.{i}" if 0 < chapter < 5 else str(i)
    done = []
    for text in texts:
        for label in re.findall(r"\{#((?:fig|tbl):\w+)", text):
            if not re.search(rf"@{label}\b", " ".join(texts)):
                WARNINGS.append(f"{label} is not mentioned in the text")
        text = re.sub(r"!\[([^\]]*)\]\(([^)]+)\)\{#(fig:\w+)( [^}]*)?\}",
                      lambda m: f"![Figure {labels[m[3]]} – {m[1]}]({(HERE / m[2]).resolve()}){{{(m[4] or '').strip()}}}",
                      text)
        text = re.sub(r"^Table: (.*?) \{#(tbl:\w+)\}$", lambda m: f"Table: Table {labels[m[2]]} – {m[1]}", text,
                      flags=re.M)
        text = re.sub(r"@((?:fig|tbl):\w+)", lambda m: labels[m[1]], text)
        done.append(text)
    return done


# ---------------------------------------------------------------- tables

def cells(line):
    return [c.strip() for c in re.split(r"(?<!\\)\|", line.strip().strip("|"))]


def width(text):
    return round(sum(1.3 if c.isupper() else 1 for c in re.sub(r"[*`]", "", text)))


def tables(text):
    """Column widths that follow the content: pandoc takes them from the dashes of the second line."""
    lines, out, i = text.split("\n"), [], 0
    while i < len(lines):
        if lines[i].startswith("|") and i + 1 < len(lines) and re.match(r"^\|[\s:|-]+\|?\s*$", lines[i + 1]):
            j = i
            while j < len(lines) and lines[j].startswith("|"):
                j += 1
            rows = [cells(l) for k, l in enumerate(lines[i:j]) if k != 1]
            n = len(rows[0])
            rows = [(r + [""] * n)[:n] for r in rows]
            weight = []
            for c in range(n):
                column = [r[c] for r in rows]
                longest = max(width(w) for v in column for w in re.split(r"[\s/_.​]+", v) or [""])
                total = sum(width(v) for v in column) / len(column)
                weight.append(max(min(longest, 17) + 3, total ** 0.62 * 2))
            scale = 200 / sum(weight)
            marks = cells(lines[i + 1])
            dashes = [(":" if m.startswith(":") else "") + "-" * max(3, round(w * scale))
                      + (":" if m.endswith(":") else "") for m, w in zip(marks, weight)]
            body = ["| " + " | ".join(r) + " |" for r in rows]
            out += [body[0], "|" + "|".join(dashes) + "|", *body[1:]]
            i = j
        else:
            out.append(lines[i])
            i += 1
    return "\n".join(out)


ZWSP = "​"


def breakable(text):
    """Long names in code can be broken after a separator, so that they fit into narrow columns."""
    def code(m):
        s = re.sub(r"([/._:=(,-])(?=\w)", r"\1" + ZWSP, m[1])
        s = re.sub(r"(?<=[a-z0-9])(?=[A-Z][a-z])", ZWSP, s) if len(s) > 14 else s
        return f"`{s}`"

    return outside_code(text, lambda p: re.sub(r"(?<!`)`([^`\n]+)`(?!`)", code, p))


# ---------------------------------------------------------------- output

PREAMBLE = r"""
\usepackage{fontspec}
\IfFontExistsTF{Times New Roman}{\setmainfont{Times New Roman}}{\setmainfont{Liberation Serif}}
\IfFontExistsTF{DejaVu Sans Mono}{\setmonofont[Scale=0.72]{DejaVu Sans Mono}}{\setmonofont[Scale=0.8]{Liberation Mono}}
\usepackage[a4paper,left=3cm,right=1.5cm,top=2cm,bottom=2cm,footskip=1cm]{geometry}
\usepackage{setspace,indentfirst,graphicx,longtable,booktabs,array,calc,caption,float,xurl,etoolbox,fvextra,enumitem,needspace}
\usepackage[section,above,below]{placeins}
\usepackage{amssymb}
\usepackage[hidelinks,unicode]{hyperref}
\singlespacing
\urlstyle{same}
\setlength{\parindent}{1.25cm}
\setlength{\parskip}{0pt}
\emergencystretch=3em
\tolerance=1200
\clubpenalty=10000 \widowpenalty=10000
\captionsetup{labelformat=empty,justification=centering,font=normalsize,skip=4pt}
\captionsetup[longtable]{justification=raggedright,singlelinecheck=false}
\setlist{nosep,leftmargin=1.25cm}
\AtBeginEnvironment{longtable}{\bodytablefont}
\newcommand{\bodytablefont}{\fontsize{12}{14.2}\selectfont}
\setlength{\LTpre}{8pt}\setlength{\LTpost}{10pt}
\setlength{\tabcolsep}{3pt}
\renewcommand{\floatpagefraction}{0.75}\renewcommand{\topfraction}{0.9}\renewcommand{\textfraction}{0.08}
\makeatletter
\renewcommand\section{\@startsection{section}{1}{0pt}{0pt}{10pt}{\centering\bfseries\fontsize{16}{19}\selectfont}}
\renewcommand\subsection{\@startsection{subsection}{2}{0pt}{12pt}{6pt}{\bfseries\normalsize}}
\renewcommand\subsubsection{\@startsection{subsubsection}{3}{0pt}{10pt}{4pt}{\bfseries\itshape\normalsize}}
\renewcommand\paragraph{\@startsection{paragraph}{4}{0pt}{8pt}{3pt}{\itshape\normalsize}}
\renewcommand\subparagraph{\@startsection{subparagraph}{5}{0pt}{8pt}{3pt}{\itshape\normalsize}}
\def\maxwidth{\ifdim\Gin@nat@width>\linewidth\linewidth\else\Gin@nat@width\fi}
\def\maxheight{\ifdim\Gin@nat@height>0.86\textheight 0.86\textheight\else\Gin@nat@height\fi}
\makeatother
\setkeys{Gin}{width=\maxwidth,height=\maxheight,keepaspectratio}
\providecommand{\tightlist}{}
\providecommand{\real}[1]{#1}
\newcounter{none}
\setcounter{secnumdepth}{-1}
\setcounter{tocdepth}{2}
\renewcommand{\contentsname}{Contents}
\raggedbottom
\DefineVerbatimEnvironment{Highlighting}{Verbatim}{breaklines,commandchars=\\\{\},fontsize=\small}
\newenvironment{Shaded}{}{}
\DeclareTextFontCommand{\textcode}{\ttfamily}
"""

TITLE = r"""
\begin{titlepage}
\centering
{\bfseries ASTANA IT UNIVERSITY\par}
\vspace{4pt}{School of Software Engineering\par}
\vspace{4.5cm}
{Alisher Medebayev, SE-2414\par Aibyn Samat, SE-2415\par}
\vspace{1.4cm}
{\bfseries\fontsize{16}{20}\selectfont Development of a Digital Legacy Platform with a Hybrid Activation Mechanism Based on Shamir's Secret Sharing\par}
\vspace{1.2cm}
{Explanatory note of the diploma project\par Working version, 26 December 2026\par}
\vspace{2.6cm}
\raggedleft Supervisor: Sh. S. Tutkyshbayeva\par
\vfill
\centering Astana, 2027
\end{titlepage}
\setcounter{page}{2}
"""


def pandoc(args, source):
    r = subprocess.run(["pandoc", "--from", "markdown+pipe_tables-implicit_figures+implicit_figures-tex_math_dollars"
                        "+autolink_bare_uris-raw_tex-raw_html-citations-example_lists-fancy_lists-subscript-superscript-auto_identifiers",
                        "--wrap=none", "--columns=20", *args], input=source, text=True, capture_output=True,
                       encoding="utf-8")
    if r.returncode:
        sys.exit(r.stderr)
    if r.stderr.strip():
        WARNINGS.extend(r.stderr.strip().split("\n"))
    return r.stdout


def latex(source):
    body = pandoc(["--to", "latex", "--no-highlight"], source)
    body = body.replace("\\begin{figure}", "\\begin{figure}[!htbp]").replace(ZWSP, "\\allowbreak{}")
    body = re.sub(r"\\begin\{verbatim\}", r"\\begin{Verbatim}[breaklines,breakanywhere,fontsize=\\small]", body)
    body = body.replace("\\end{verbatim}", "\\end{Verbatim}")
    # Without room for its first rows a table starts on the next page (otherwise longtable repeats its head there).
    body = body.replace("{\\def\\LTcaptype", "\\par\\Needspace*{9\\baselineskip}\n{\\def\\LTcaptype")
    body = body.replace("\\begin{longtable}", "\\par\\Needspace*{9\\baselineskip}\n\\begin{longtable}")
    body = re.sub(r"\\begin\{longtable\}.*?\\end\{longtable\}",
                  lambda m: re.sub(r" \\\\$(?!\n\\(?:midrule|bottomrule))", r" \\\\\\addlinespace[3pt]", m[0], flags=re.M), body, flags=re.S)
    body = body.replace("\\addlinespace[3pt]\n\\end{longtable}", "\n\\end{longtable}")
    # Keep a heading together with the beginning of its text.
    body = re.sub(r"^(\\(?:sub)*section\{)", r"\\par\\Needspace*{5\\baselineskip}\n\1", body, flags=re.M)
    return body


def markdown():
    entries, order = references(), []
    main = number([read(HERE / f) for f in MAIN])
    main = [cite(t, entries, order) for t in main]
    unused = [k for k in entries if k not in order]
    if unused:
        WARNINGS.append(f"sources without a citation: {unused}")
    abstract = read(DOCS / "00-abstract.md")
    abstracts = [re.sub(r"^## ", "# ", "## " + p) for p in re.split(r"^## ", abstract, flags=re.M)[1:]]
    ai = [read(HERE / AI_USE)] if (HERE / AI_USE).exists() else []
    if not ai:
        WARNINGS.append(f"{AI_USE} is missing: the statement on the use of AI tools is added by the authors")
    sources = "# References\n\n" + "\n\n".join(f"\\[{i}\\] {entries[k]}" for i, k in enumerate(order, 1))
    front = [tables(breakable(t)) for t in abstracts]
    body = [tables(breakable(t)) for t in main + ai] + [sources]
    back = []
    for i, (title, parts) in enumerate(appendices()):
        letter = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"[i]
        state = {"fig": 0}
        text = "\n\n".join(adapt(path, t, letter, state) for path, t in parts)
        note = ("*Source numbers in this appendix refer to its own list.*\n\n" if re.search(r"^#+ References", text, re.M)
                else "")
        back.append(tables(breakable(f"# Appendix {letter}. {title}\n\n{note}{text}")))
    return front, body, back


def main():
    OUT.mkdir(exist_ok=True)
    front, body, back = markdown()
    brk = "\n\\clearpage\n"
    tex = (r"\documentclass[14pt,a4paper]{extarticle}" + PREAMBLE + "\\begin{document}\n" + TITLE
           + brk.join(latex(t) for t in front) + brk + "\\tableofcontents" + brk
           + brk.join(latex(t) for t in body[:-1]) + brk + "\\begingroup\\raggedright\n" + latex(body[-1])
           + "\n\\endgroup\n\\label{mainend}" + brk
           + "\\renewcommand{\\bodytablefont}{\\fontsize{8}{9.6}\\selectfont}\n\\fontsize{12}{14.4}\\selectfont\n"
           + "\\captionsetup{font=small}\n\\addtocontents{toc}{\\protect\\setcounter{tocdepth}{1}}\n"
           + brk.join(latex(t).replace("[!htbp]", "[H]") for t in back) + "\n\\end{document}\n")
    # The pictures lie next to thesis.tex, so the folder can be compiled anywhere.
    (OUT / "img").mkdir(exist_ok=True)
    for path in set(re.findall(r"\{(" + re.escape(str(ROOT)) + r"/[^}]+\.png)\}", tex)):
        shutil.copy(path, OUT / "img" / Path(path).name)
        tex = tex.replace("{" + path + "}", "{img/" + Path(path).name + "}")
    (OUT / "thesis.tex").write_text(tex, encoding="utf-8")
    for _ in range(3):
        r = subprocess.run(["xelatex", "-interaction=nonstopmode", "-halt-on-error", "thesis.tex"], cwd=OUT,
                           capture_output=True, text=True, errors="replace")
        if r.returncode:
            sys.exit("\n".join(r.stdout.split("\n")[-40:]))
    log = read(OUT / "thesis.log")
    missing = set(re.findall(r"Missing character: There is no (\S+)", log))
    if missing:
        WARNINGS.append(f"characters without a glyph: {missing}")
    aux = read(OUT / "thesis.aux")
    pages = re.search(r"\\newlabel\{mainend\}\{\{[^}]*\}\{(\d+)\}", aux)[1]
    print("Last page of the references:", pages)
    print("Overfull boxes over 10 pt:", sum(float(x) > 10 for x in re.findall(r"Overfull \\hbox \(([\d.]+)pt", log)))
    if "--no-docx" not in sys.argv:
        import docx_output
        docx_output.write(front, body, back, pandoc, OUT / "thesis.docx", ZWSP)
    for f in OUT.glob("thesis.*"):
        if f.suffix not in (".tex", ".pdf", ".docx"):
            f.unlink()
    for w in WARNINGS:
        print("warning:", w)


if __name__ == "__main__":
    main()
