const fs = require("fs");
const path = require("path");
const {
  Document, Packer, Paragraph, TextRun, Table, TableRow, TableCell, ImageRun,
  Header, Footer, AlignmentType, LevelFormat, HeadingLevel, BorderStyle, WidthType,
  ShadingType, PageNumber, PageBreak, VerticalAlign, TabStopType,
} = require("docx");

const C = require("./content");
const R = require("./review");

const FONT = "Arial";
const BODY = 22; // 11 pt
const TBL = 19; // 9.5 pt
const CONTENT_W = 9026; // A4 with 1" margins
const HEAD_FILL = "DCE6F2";
const BORDER = { style: BorderStyle.SINGLE, size: 4, color: "A6B4C8" };
const BORDERS = { top: BORDER, bottom: BORDER, left: BORDER, right: BORDER };

// ---------- text helpers ----------
function runs(text, opts = {}) {
  const out = [];
  const parts = String(text).split(/(\*\*[^*]+\*\*)/g).filter((s) => s.length);
  for (const part of parts) {
    const bold = part.startsWith("**") && part.endsWith("**");
    out.push(new TextRun({
      text: bold ? part.slice(2, -2) : part,
      bold: bold || opts.bold,
      italics: opts.italics,
      size: opts.size || BODY,
      font: FONT,
      color: opts.color,
    }));
  }
  return out;
}

function para(text, opts = {}) {
  return new Paragraph({
    children: runs(text, opts),
    spacing: { after: opts.after ?? 120, before: opts.before ?? 0, line: opts.line ?? 276 },
    alignment: opts.align,
    keepNext: opts.keepNext,
  });
}

function bullets(items, opts = {}) {
  return items.map((t) => new Paragraph({
    numbering: { reference: "bullets", level: 0 },
    children: runs(t, opts),
    spacing: { after: 60, line: 264 },
  }));
}

function h1(text) {
  return new Paragraph({ heading: HeadingLevel.HEADING_1, children: [new TextRun({ text, font: FONT })] });
}
function h2(text) {
  return new Paragraph({ heading: HeadingLevel.HEADING_2, children: [new TextRun({ text, font: FONT })] });
}
function caption(text) {
  return new Paragraph({
    children: [new TextRun({ text, italics: true, size: 20, font: FONT, color: "404040" })],
    alignment: AlignmentType.CENTER,
    spacing: { before: 60, after: 200 },
  });
}
function tableCaption(text) {
  return new Paragraph({
    children: [new TextRun({ text, bold: true, size: 20, font: FONT, color: "1F3864" })],
    spacing: { before: 120, after: 80 },
    keepNext: true,
  });
}

// ---------- table helper ----------
function cell(text, width, opts = {}) {
  const lines = String(text).split("\n");
  return new TableCell({
    width: { size: width, type: WidthType.DXA },
    borders: BORDERS,
    shading: opts.fill ? { fill: opts.fill, type: ShadingType.CLEAR, color: "auto" } : undefined,
    margins: { top: 60, bottom: 60, left: 90, right: 90 },
    verticalAlign: opts.vAlign || VerticalAlign.TOP,
    children: lines.map((l, i) => new Paragraph({
      children: runs(l, { size: TBL, bold: opts.bold, italics: opts.italics && i > 0, color: opts.color }),
      spacing: { after: i === lines.length - 1 ? 0 : 60, line: 252 },
      alignment: opts.align,
    })),
  });
}

function table(cols, head, rows, opts = {}) {
  const total = cols.reduce((a, b) => a + b, 0);
  if (total !== CONTENT_W) throw new Error(`table width ${total} != ${CONTENT_W}`);
  const trs = [];
  if (head) {
    trs.push(new TableRow({
      tableHeader: true,
      cantSplit: true,
      children: head.map((h, i) => cell(h, cols[i], { bold: true, fill: HEAD_FILL })),
    }));
  }
  rows.forEach((r) => {
    trs.push(new TableRow({
      cantSplit: true,
      children: r.map((v, i) => cell(v, cols[i], {
        bold: opts.boldFirst && i === 0,
        fill: opts.firstFill && i === 0 ? "F2F5F9" : undefined,
        align: opts.center && opts.center.includes(i) ? AlignmentType.CENTER : undefined,
      })),
    }));
  });
  return new Table({ width: { size: CONTENT_W, type: WidthType.DXA }, columnWidths: cols, rows: trs });
}

function spacer(after = 120) {
  return new Paragraph({ children: [], spacing: { after } });
}

function image(file, widthPx) {
  const buf = fs.readFileSync(file);
  const w = buf.readUInt32BE(16), h = buf.readUInt32BE(20);
  return new Paragraph({
    alignment: AlignmentType.CENTER,
    keepNext: true,
    spacing: { before: 120, after: 40 },
    children: [new ImageRun({
      type: "png",
      data: buf,
      transformation: { width: widthPx, height: Math.round((widthPx * h) / w) },
      altText: { title: path.basename(file), description: path.basename(file), name: path.basename(file) },
    })],
  });
}

// ---------- document body ----------
const body = [];
const M = C.meta;

// Title block
body.push(new Paragraph({
  children: [new TextRun({ text: M.course.toUpperCase(), font: FONT, size: 20, bold: true, color: "2E5C8A" })],
  spacing: { after: 80 },
}));
body.push(new Paragraph({
  heading: HeadingLevel.TITLE,
  children: [new TextRun({ text: M.title, font: FONT })],
}));
body.push(new Paragraph({
  children: [new TextRun({ text: M.project, font: FONT, size: 24, italics: true, color: "404040" })],
  spacing: { after: 200 },
}));
body.push(table([2200, 6826], null, [
  ["Student", M.student],
  ["University", `${M.university}, Software Engineering`],
  ["Chosen system", "Diploma project (allowed by Section 2 of the assignment)"],
  ["Date", M.date],
], { boldFirst: true, firstFill: true }));
body.push(spacer(160));
C.intro.forEach((t) => body.push(para(t)));

// ---------- Task 1 ----------
body.push(h1("1. System Overview and Stakeholder Matrix (Task 1)"));
body.push(h2("1.1 System overview"));
body.push(para(C.overview));
body.push(h2("1.2 Stakeholder matrix"));
body.push(para("Eight stakeholder groups were identified. They cover end users, the business sponsor, operational staff, security and compliance, external providers and the approver of the requirements."));
body.push(tableCaption("Table 1. Stakeholder identification matrix"));
body.push(table([2050, 1500, 3976, 1500],
  ["Stakeholder", "Category", "Interests and goals", "Influence"],
  C.stakeholders, { boldFirst: true }));

// ---------- Task 2 ----------
body.push(h1("2. Simulated Stakeholder Interviews (Task 2)"));
body.push(h2("2.1 Elicitation script"));
body.push(para("The script contains ten open-ended questions; none can be answered with a simple yes or no. The same script was used with both stakeholders, and the wording was adapted to the role where needed."));
body.push(tableCaption("Table 2. Interview script"));
body.push(table([600, 5626, 2800],
  ["No.", "Open-ended question", "Purpose"],
  C.script.map((r, i) => [`Q${i + 1}`, r[0], r[1]]), { center: [0] }));

body.push(h2("2.2 Interview A: Owner (end user)"));
body.push(table([1700, 7326], null, C.interviewA.profile, { boldFirst: true, firstFill: true }));
body.push(tableCaption("Table 3. Interview A log: Question → Stakeholder response → Derived requirement or need"));
body.push(table([700, 5126, 3200],
  ["Q", "Stakeholder response", "Derived requirement / need"],
  C.interviewA.log, { center: [0] }));

body.push(h2("2.3 Interview B: Product owner and platform operator"));
body.push(table([1700, 7326], null, C.interviewB.profile, { boldFirst: true, firstFill: true }));
body.push(tableCaption("Table 4. Interview B log: Question → Stakeholder response → Derived requirement or need"));
body.push(table([1100, 4826, 3100],
  ["Q", "Stakeholder response", "Derived requirement / need"],
  C.interviewB.log, { center: [] }));

body.push(h2("2.4 Conflicts found between the stakeholders"));
body.push(...bullets(C.conflicts));

// ---------- Diagrams ----------
body.push(h1("3. Process Models"));
body.push(h2("3.1 Requirements engineering process"));
C.fig1Text.forEach((t) => body.push(para(t)));
body.push(image(path.join(__dirname, "../diagrams/fig1-re-process.png"), 602));
body.push(caption("Figure 1. Requirements engineering process of the project: actors, activities and decision points"));

body.push(new Paragraph({ heading: HeadingLevel.HEADING_2, pageBreakBefore: true,
  children: [new TextRun({ text: "3.2 Activity diagram: hybrid activation", font: FONT })] }));
body.push(image(path.join(__dirname, "../diagrams/fig2-activation-activity.png"), 560));
body.push(caption("Figure 2. Activity diagram of the hybrid activation with decision points"));
C.fig2Text.forEach((t) => body.push(para(t)));

// ---------- Task 3 ----------
body.push(h1("4. Functional Requirements Specification (Task 3)"));
body.push(para("Each requirement is atomic, uses the “The system shall…” form, has a MoSCoW priority and a testable acceptance criterion. The Trace column gives the interview answer it comes from (A = interview A, B = interview B) and the corresponding ID in the diploma specification. All four MoSCoW categories are used: ten Must, one Should, one Could and one Won't."));
body.push(tableCaption("Table 5. Functional requirements"));
body.push(table([720, 2900, 1100, 3006, 1300],
  ["ID", "Requirement", "MoSCoW", "Acceptance criterion", "Trace"],
  C.fr, { boldFirst: true }));

// ---------- Task 4 ----------
body.push(h1("5. Non-Functional Requirements Specification (Task 4)"));
body.push(para(C.nfrIntro));
body.push(tableCaption("Table 6. Non-functional requirements"));
body.push(table([900, 1300, 3326, 3500],
  ["ID", "Category", "Requirement", "Metric and verification"],
  C.nfr, { boldFirst: true }));

// ---------- Task 5 ----------
body.push(h1("6. Requirement Risk Analysis (Task 5)"));
body.push(para(C.riskIntro));
body.push(tableCaption("Table 7. Requirement risk register"));
body.push(table([620, 2330, 900, 900, 1650, 2626],
  ["ID", "Risk and cause", "Likeli­hood", "Impact", "Possible consequence", "Mitigation"],
  C.risks, { boldFirst: true, center: [2, 3] }));

// ---------- Review questions ----------
body.push(h1("7. Review and Defense Questions"));
R.forEach((item) => {
  body.push(new Paragraph({
    children: runs(item.q, { bold: true, color: "1F3864" }),
    spacing: { before: 200, after: 100 },
    keepNext: true,
  }));
  item.a.forEach((blk) => {
    if (blk.p) body.push(para(blk.p));
    if (blk.b) { body.push(...bullets(blk.b)); body.push(spacer(60)); }
    if (blk.t) { body.push(table(blk.t.cols, blk.t.head, blk.t.rows, { boldFirst: true })); body.push(spacer(80)); }
  });
});

// ---------- Appendix ----------
body.push(h1("Appendix A. Glossary"));
body.push(table([2200, 6826], ["Term", "Definition"], [
  ["Capsule", "An encrypted set of data (credentials, instructions, files, messages) intended for one or more recipients."],
  ["Owner", "A registered user who creates capsules and chooses trusted persons and recipients."],
  ["Trusted person", "A relative or friend chosen by the owner who holds one share of the key and confirms the event in the Telegram Mini App."],
  ["Recipient", "A person who receives a capsule after release, through the Telegram Mini App."],
  ["Check-in", "An “Are you OK?” message to the owner that is answered with one tap."],
  ["Missed check-in", "A check-in that was delivered on at least one channel (transport confirmation) and was not answered within its response window. An undelivered check-in is never a missed check-in (FR-10)."],
  ["Transport confirmation", "A final delivery status from the SMS provider or a successful Telegram Bot API response. It does not prove that the owner read the message."],
  ["k of n", "The owner chooses n trusted persons; any k of them can rebuild the key, while k − 1 shares reveal nothing (Shamir's Secret Sharing)."],
  ["Waiting period", "1–60 days after the k-th confirmation; the owner is notified every 24 hours and can cancel."],
  ["Release delay", "An extra delay of 0–365 days for an individual capsule after the waiting period ends."],
  ["Zero-knowledge", "The server never has plaintext content, master passwords, unencrypted private keys or a complete capsule key."],
  ["MoSCoW", "Prioritisation into Must, Should, Could and Won't (not in this version)."],
], { boldFirst: true }));

// ---------- document ----------
const doc = new Document({
  creator: "Alisher Medebaev",
  title: M.title,
  description: `${M.course}: ${M.project}`,
  styles: {
    default: { document: { run: { font: FONT, size: BODY } } },
    paragraphStyles: [
      { id: "Title", name: "Title", basedOn: "Normal", next: "Normal", quickFormat: true,
        run: { font: FONT, size: 40, bold: true, color: "1F3864" },
        paragraph: { spacing: { before: 0, after: 120 }, keepNext: true } },
      { id: "Heading1", name: "Heading 1", basedOn: "Normal", next: "Normal", quickFormat: true,
        run: { font: FONT, size: 30, bold: true, color: "1F3864" },
        paragraph: { spacing: { before: 360, after: 140 }, keepNext: true, outlineLevel: 0 } },
      { id: "Heading2", name: "Heading 2", basedOn: "Normal", next: "Normal", quickFormat: true,
        run: { font: FONT, size: 25, bold: true, color: "2E5C8A" },
        paragraph: { spacing: { before: 240, after: 100 }, keepNext: true, outlineLevel: 1 } },
    ],
  },
  numbering: {
    config: [{
      reference: "bullets",
      levels: [{ level: 0, format: LevelFormat.BULLET, text: "•", alignment: AlignmentType.LEFT,
        style: { paragraph: { indent: { left: 540, hanging: 270 } } } }],
    }],
  },
  sections: [{
    properties: {
      page: {
        size: { width: 11906, height: 16838 },
        margin: { top: 1440, right: 1440, bottom: 1440, left: 1440, header: 600, footer: 600 },
      },
    },
    headers: {
      default: new Header({
        children: [new Paragraph({
          tabStops: [{ type: TabStopType.RIGHT, position: CONTENT_W }],
          border: { bottom: { style: BorderStyle.SINGLE, size: 4, color: "A6B4C8", space: 4 } },
          children: [
            new TextRun({ text: "Software Architecture · Assignment 1", font: FONT, size: 17, color: "606060" }),
            new TextRun({ text: "\tA. Medebaev, SE-2414", font: FONT, size: 17, color: "606060" }),
          ],
        })],
      }),
    },
    footers: {
      default: new Footer({
        children: [new Paragraph({
          alignment: AlignmentType.CENTER,
          children: [new TextRun({ children: [PageNumber.CURRENT], font: FONT, size: 18, color: "606060" })],
        })],
      }),
    },
    children: body,
  }],
});

const out = process.argv[2] || "out.docx";
Packer.toBuffer(doc).then((buf) => { fs.writeFileSync(out, buf); console.log("wrote", out, buf.length); });
