"""Draw the two assignment diagrams with cairo (manual layout)."""
import math
import sys
import cairocffi as cairo

FONT = "Liberation Sans"
INK = (0.18, 0.22, 0.29)
LINE = (0.29, 0.33, 0.41)
RED = (0.77, 0.19, 0.19)
GREEN = (0.18, 0.52, 0.35)
GREY = (0.45, 0.48, 0.55)


def hexrgb(h):
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) / 255 for i in (0, 2, 4))


class Canvas:
    def __init__(self, w, h, scale, path):
        self.w, self.h, self.path = w, h, path
        self.fs = 1.0
        self.surf = cairo.ImageSurface(cairo.FORMAT_RGB24, int(w * scale), int(h * scale))
        c = self.c = cairo.Context(self.surf)
        c.scale(scale, scale)
        c.set_source_rgb(1, 1, 1)
        c.paint()
        c.set_line_join(cairo.LINE_JOIN_ROUND)
        c.set_line_cap(cairo.LINE_CAP_ROUND)

    # ---------- text ----------
    def font(self, size, bold=False, italic=False):
        self.c.select_font_face(
            FONT,
            cairo.FONT_SLANT_ITALIC if italic else cairo.FONT_SLANT_NORMAL,
            cairo.FONT_WEIGHT_BOLD if bold else cairo.FONT_WEIGHT_NORMAL,
        )
        self.c.set_font_size(size)

    def text(self, x, y, s, size=15, bold=False, italic=False, color=INK, align="center", lh=1.22, bg=False):
        """Multi-line text; (x, y) is the centre of the block for align=center,
        or the left/right edge for align=left/right."""
        size = size * self.fs
        self.font(size, bold, italic)
        lines = s.split("\n")
        asc = size * 0.75
        total = size * lh * (len(lines) - 1) + asc
        top = y - total / 2 + asc
        widths = [self.c.text_extents(l)[4] for l in lines]
        if bg:
            mw = max(widths)
            if align == "center":
                bx = x - mw / 2
            elif align == "left":
                bx = x
            else:
                bx = x - mw
            self.c.set_source_rgb(1, 1, 1)
            self.c.rectangle(bx - 3, y - total / 2 - 3, mw + 6, total + size * 0.3 + 6)
            self.c.fill()
        self.c.set_source_rgb(*color)
        for i, (l, w) in enumerate(zip(lines, widths)):
            if align == "center":
                tx = x - w / 2
            elif align == "left":
                tx = x
            else:
                tx = x - w
            self.c.move_to(tx, top + i * size * lh)
            self.c.show_text(l)

    # ---------- shapes ----------
    def rrect(self, x, y, w, h, r):
        c = self.c
        c.new_path()
        c.arc(x + w - r, y + r, r, -math.pi / 2, 0)
        c.arc(x + w - r, y + h - r, r, 0, math.pi / 2)
        c.arc(x + r, y + h - r, r, math.pi / 2, math.pi)
        c.arc(x + r, y + r, r, math.pi, 3 * math.pi / 2)
        c.close_path()

    def panel(self, x, y, w, h, fill, stroke, title, sub=None, tsize=16):
        self.rrect(x, y, w, h, 12)
        self.c.set_source_rgb(*hexrgb(fill))
        self.c.fill_preserve()
        self.c.set_source_rgb(*hexrgb(stroke))
        self.c.set_line_width(1.4)
        self.c.stroke()
        n = title.count("\n") + 1
        ty = y + 14 + n * tsize * 0.6
        self.text(x + w / 2, ty, title, size=tsize, bold=True)
        if sub:
            self.text(x + w / 2, ty + n * tsize * 0.62 + 10, sub, size=12.5, color=GREY, italic=True)

    def box(self, cx, cy, w, h, label, size=14.5, fill=(1, 1, 1)):
        self.rrect(cx - w / 2, cy - h / 2, w, h, 10)
        self.c.set_source_rgb(*fill)
        self.c.fill_preserve()
        self.c.set_source_rgb(*LINE)
        self.c.set_line_width(1.4)
        self.c.stroke()
        self.text(cx, cy, label, size=size)
        return dict(cx=cx, cy=cy, l=cx - w / 2, r=cx + w / 2, t=cy - h / 2, b=cy + h / 2)

    def diamond(self, cx, cy, w, h, label, size=14):
        c = self.c
        c.move_to(cx, cy - h / 2)
        c.line_to(cx + w / 2, cy)
        c.line_to(cx, cy + h / 2)
        c.line_to(cx - w / 2, cy)
        c.close_path()
        c.set_source_rgb(1, 1, 1)
        c.fill_preserve()
        c.set_source_rgb(*LINE)
        c.set_line_width(1.4)
        c.stroke()
        self.text(cx, cy, label, size=size)
        return dict(cx=cx, cy=cy, l=cx - w / 2, r=cx + w / 2, t=cy - h / 2, b=cy + h / 2)

    def start(self, cx, cy, r=9):
        self.c.new_path()
        self.c.arc(cx, cy, r, 0, 2 * math.pi)
        self.c.set_source_rgb(*INK)
        self.c.fill()

    def end(self, cx, cy, r=11):
        self.c.new_path()
        self.c.arc(cx, cy, r, 0, 2 * math.pi)
        self.c.set_source_rgb(1, 1, 1)
        self.c.fill_preserve()
        self.c.set_source_rgb(*INK)
        self.c.set_line_width(1.6)
        self.c.stroke()
        self.c.new_path()
        self.c.arc(cx, cy, r - 4.5, 0, 2 * math.pi)
        self.c.fill()

    def connector(self, cx, cy, letter, r=13):
        self.c.new_path()
        self.c.arc(cx, cy, r, 0, 2 * math.pi)
        self.c.set_source_rgb(1, 1, 1)
        self.c.fill_preserve()
        self.c.set_source_rgb(*INK)
        self.c.set_line_width(1.6)
        self.c.stroke()
        self.text(cx, cy + 0.5, letter, size=14, bold=True)

    def arrow(self, pts, color=LINE, dashed=False, width=1.5):
        c = self.c
        c.set_source_rgb(*color)
        c.set_line_width(width)
        if dashed:
            c.set_dash([6, 4])
        c.move_to(*pts[0])
        for p in pts[1:]:
            c.line_to(*p)
        c.stroke()
        c.set_dash([])
        (x1, y1), (x2, y2) = pts[-2], pts[-1]
        a = math.atan2(y2 - y1, x2 - x1)
        L, Wd = 10, 4.6
        c.move_to(x2, y2)
        c.line_to(x2 - L * math.cos(a) + Wd * math.sin(a), y2 - L * math.sin(a) - Wd * math.cos(a))
        c.line_to(x2 - L * math.cos(a) - Wd * math.sin(a), y2 - L * math.sin(a) + Wd * math.cos(a))
        c.close_path()
        c.fill()

    def save(self):
        self.surf.write_to_png(self.path)


# =====================================================================
# Figure 1: requirements engineering process of the project
# =====================================================================
def re_process(path, scale=3):
    W, H = 1070, 602
    cv = Canvas(W, H, scale, path)
    cv.fs = 0.95
    pw, gap, x0 = 162, 17, 6
    xs = [x0 + i * (pw + gap) for i in range(6)]
    cxs = [x + pw / 2 for x in xs]
    ptop, pbot = 52, 547
    s = {1: 128, 2: 226, 3: 318, 4: 410, 5: 500}
    bw, bh = 150, 72
    dw = 142

    panels = [
        ("#FFF5F5", "#E8A0A0", "1. Stakeholder\nidentification", None),
        ("#EBF4FF", "#90B4E0", "2. Elicitation", "team, respondents"),
        ("#F0FFF4", "#8CC9A0", "3. Analysis and\nnegotiation", None),
        ("#FFFAF0", "#E0B97A", "4. Specification", "team"),
        ("#FAF5FF", "#B794D4", "5. Validation", "team, supervisor"),
        ("#F2F5F9", "#A0AEC0", "6. Requirements\nmanagement", None),
    ]
    for (f, st, t, sub), x in zip(panels, xs):
        cv.panel(x, ptop, pw, pbot - ptop, f, st, t, sub)

    # column 0: stakeholder identification (top -> down)
    cv.start(cxs[0], s[1] + 22)
    c0 = [
        cv.box(cxs[0], s[2], bw, bh, "List all affected\nparties: users,\noperator, regulator"),
        cv.box(cxs[0], s[3], bw, bh, "Classify: end users,\nsponsor, operations,\ncompliance"),
        cv.box(cxs[0], s[4], bw, bh, "Record interests\nand influence\n(Table 1)"),
    ]
    cv.arrow([(cxs[0], s[1] + 31), (cxs[0], c0[0]["t"])])
    cv.arrow([(cxs[0], c0[0]["b"]), (cxs[0], c0[1]["t"])])
    cv.arrow([(cxs[0], c0[1]["b"]), (cxs[0], c0[2]["t"])])

    # column 1: elicitation (top -> down)
    c1 = [
        cv.box(cxs[1], s[2], bw, bh, "Prepare interview\nguide (15 open\nquestions, consent)"),
        cv.box(cxs[1], s[3], bw, bh, "Interview three\nowners (I-01…I-03,\nOctober 2026)"),
        cv.box(cxs[1], s[4], bw, bh, "Analyse existing\nsystems, literature,\nKazakhstan law"),
    ]
    g01 = xs[1] - gap / 2
    cv.arrow([(c0[2]["r"], s[4]), (g01, s[4]), (g01, s[2]), (c1[0]["l"], s[2])])
    cv.arrow([(cxs[1], c1[0]["b"]), (cxs[1], c1[1]["t"])])
    cv.arrow([(cxs[1], c1[1]["b"]), (cxs[1], c1[2]["t"])])

    # column 2: analysis (bottom -> up)
    c2 = {
        4: cv.box(cxs[2], s[4], bw, bh, "Extract findings\nF-01…F-16 from\nthe notes"),
        3: cv.box(cxs[2], s[3], bw, bh, "Verify findings\n(≥ 2 interviews) or\nmark assumption"),
        2: cv.box(cxs[2], s[2], bw, bh, "Resolve conflicts,\nset MoSCoW\npriorities"),
    }
    cv.arrow([(c1[2]["r"], s[4]), (c2[4]["l"], s[4])])
    cv.arrow([(cxs[2], c2[4]["t"]), (cxs[2], c2[3]["b"])])
    cv.arrow([(cxs[2], c2[3]["t"]), (cxs[2], c2[2]["b"])])

    # column 3: specification (top -> down)
    c3 = {
        2: cv.box(cxs[3], s[2], bw, bh, "Write FR and NFR\n(\"The system\nshall…\")"),
        3: cv.box(cxs[3], s[3], bw, bh, "Add acceptance\ncriterion and source\nto each requirement"),
        4: cv.box(cxs[3], s[4], bw, bh, "Model: context, use\ncase, state machine,\nactivity diagrams"),
    }
    cv.arrow([(c2[2]["r"], s[2]), (c3[2]["l"], s[2])])
    cv.arrow([(cxs[3], c3[2]["b"]), (cxs[3], c3[3]["t"])])
    cv.arrow([(cxs[3], c3[3]["b"]), (cxs[3], c3[4]["t"])])

    # column 4: validation (bottom -> up)
    c4 = {
        4: cv.box(cxs[4], s[4], bw, bh, "Cross-review in a\npull request\n(second member)"),
        3: cv.box(cxs[4], s[3], bw, bh, "Supervisor review\nand written\ncomments"),
        2: cv.diamond(cxs[4], s[2], dw, 84, "Approved?"),
    }
    cv.arrow([(c3[4]["r"], s[4]), (c4[4]["l"], s[4])])
    cv.arrow([(cxs[4], c4[4]["t"]), (cxs[4], c4[3]["b"])])
    cv.arrow([(cxs[4], c4[3]["t"]), (cxs[4], c4[2]["b"])])

    # column 5: management (top -> down)
    c5 = {
        2: cv.box(cxs[5], s[2], bw, bh, "Freeze baseline\n(tag pre-defense-1,\n24.10.2026)"),
        3: cv.box(cxs[5], s[3], bw, bh, "Change request or\nnew evidence; impact\nanalysis via RTM"),
        4: cv.diamond(cxs[5], s[4], dw, 84, "Accept\nchange?"),
        5: cv.box(cxs[5], s[5], bw, 62, "Backlog with reason\n(Won't / version 2)"),
    }
    cv.arrow([(c4[2]["r"], s[2]), (c5[2]["l"], s[2])])
    cv.text((c4[2]["r"] + c5[2]["l"]) / 2, s[2] - 12, "yes", size=13, color=INK, bg=True)
    cv.arrow([(cxs[5], c5[2]["b"]), (cxs[5], c5[3]["t"])], dashed=True)
    cv.arrow([(cxs[5], c5[3]["b"]), (cxs[5], c5[4]["t"])])
    cv.arrow([(cxs[5], c5[4]["b"]), (cxs[5], c5[5]["t"])])
    cv.text(cxs[5] + 14, (c5[4]["b"] + c5[5]["t"]) / 2, "no", size=13, align="left", bg=True)

    # loop: not approved -> back to analysis (over the top)
    g34 = xs[4] - gap / 2
    rx = cxs[2] + 62
    cv.arrow([(c4[2]["l"], s[2]), (g34, s[2]), (g34, 24), (rx, 24), (rx, c2[2]["t"])], color=RED)
    cv.text((rx + g34) / 2, 24, "no: rework the analysis", size=13, color=RED, bg=True)

    # loop: change accepted -> back to specification (under the bottom)
    g45 = xs[5] - gap / 2
    lx = cxs[3] + 40
    yb = pbot + 26
    cv.arrow([(c5[4]["l"], s[4]), (g45, s[4]), (g45, yb), (lx, yb), (lx, c3[4]["b"])], color=GREEN)
    cv.text((lx + g45) / 2, yb, "yes: new version of the specification", size=13, color=GREEN, bg=True)
    cv.save()


# =====================================================================
# Figure 2: activity diagram of the hybrid activation
# =====================================================================
def activation(path, scale=3):
    W, H = 1000, 1440
    cv = Canvas(W, H, scale, path)
    cv.fs = 1.12
    ox, px, tx, rx = 116, 422, 716, 910
    st = (0.42, 0.45, 0.52)

    def state(y, label):
        pass

    # start and connector A
    cv.start(px, 86)
    cv.connector(px + 120, 86, "A")
    r1 = cv.box(px, 150, 300, 64, "Send check-in \"Are you OK?\"\n(Telegram / SMS)")
    cv.arrow([(px, 95), (px, r1["t"])])
    cv.arrow([(px + 120, 99), (px + 120, r1["t"])])
    state(100, "ACTIVE")

    r2 = cv.diamond(px, 258, 236, 100, "Delivery confirmed\non any channel?")
    cv.arrow([(px, r1["b"]), (px, r2["t"])])
    # no: freeze and retry
    cv.arrow([(r2["r"], r2["cy"]), (588, r2["cy"]), (588, 140), (r1["r"], 140)])
    cv.text(560, r2["cy"] - 14, "no", size=12.5, align="right", bg=True)

    r3 = cv.diamond(ox, 372, 205, 104, "Owner answers\n\"I'm OK\" in time?")
    cv.arrow([(px, r2["b"]), (px, 372), (r3["r"], 372)])
    cv.text(px + 8, 330, "yes", size=12.5, align="left", bg=True)
    # yes: answered -> back to sending at next interval
    cv.arrow([(ox, r3["t"]), (ox, 160), (r1["l"], 160)])
    cv.text(ox - 6, 270, "yes", size=12.5, align="right", bg=True)

    r4 = cv.diamond(px, 495, 220, 100, "Was it the final\ncheck-in (day 3)?")
    cv.arrow([(ox, r3["b"]), (ox, 495), (r4["l"], 495)])
    cv.text(ox + 8, 448, "no", size=12.5, align="left", bg=True)
    # no: repeated / final check-in
    cv.arrow([(r4["r"], r4["cy"]), (601, r4["cy"]), (601, 160), (r1["r"], 160)])
    cv.text(560, r4["cy"] - 14, "no", size=12.5, align="right", bg=True)
    state(440, "CHECK-IN PENDING")

    r5 = cv.box(px, 625, 300, 70, "Notify trusted persons\n(Telegram, SMS as fallback)")
    cv.arrow([(px, r4["b"]), (px, r5["t"])])
    cv.text(px + 8, 568, "yes", size=12.5, align="left", bg=True)
    state(675, "AWAITING CONFIRMATION")

    r6 = cv.box(tx, 720, 180, 70, "Trusted person\nfinds out what\nhappened")
    cv.arrow([(r5["r"], 625), (tx, 625), (tx, r6["t"])])
    r7 = cv.box(tx, 828, 180, 96, "Trusted person\nconfirms in two\nsteps; share is\nre-encrypted")
    cv.arrow([(tx, r6["b"]), (tx, r7["t"])])

    r8 = cv.diamond(px, 920, 230, 96, "k distinct\nconfirmations?")
    cv.arrow([(tx, r7["b"]), (tx, 920), (r8["r"], 920)])
    # no: wait for more confirmations
    cv.arrow([(px, r8["t"]), (px, 720), (r6["l"], 720)])
    cv.text(px + 8, 790, "no", size=12.5, align="left", bg=True)

    r9 = cv.box(px, 1040, 300, 70, "Start waiting period (1–60 d);\nnotify owner every 24 h")
    cv.arrow([(px, r8["b"]), (px, r9["t"])])
    cv.text(px + 8, 985, "yes", size=12.5, align="left", bg=True)
    state(1090, "WAITING PERIOD")

    r10 = cv.diamond(ox, 1160, 212, 110, "Owner cancels\nwith master\npassword?")
    cv.arrow([(r9["l"], 1040), (ox, 1040), (ox, r10["t"])])
    r11 = cv.box(ox, 1285, 190, 70, "Shares deleted,\ntrusted persons\nnotified")
    cv.arrow([(ox, r10["b"]), (ox, r11["t"])])
    cv.text(ox + 8, 1228, "yes", size=12.5, align="left", bg=True)
    cv.connector(ox, 1352, "A")
    cv.arrow([(ox, r11["b"]), (ox, 1339)])

    r12 = cv.box(px, 1240, 300, 70, "Release shares of each capsule\nafter its delay (0–365 d)")
    cv.arrow([(r10["r"], 1160), (px, 1160), (px, r12["t"])])
    cv.text(r10["r"] + 8, 1146, "no", size=12.5, align="left", bg=True)
    state(1290, "RELEASED")

    r13 = cv.box(rx, 1240, 160, 70, "Recipient gets\nTelegram\nnotification")
    cv.arrow([(r12["r"], 1240), (r13["l"], 1240)])
    r14 = cv.box(rx, 1328, 160, 70, "Recipient rebuilds\nkey, decrypts\ncapsule")
    cv.arrow([(rx, r13["b"]), (rx, r14["t"])])
    cv.arrow([(rx, r14["b"]), (rx, 1397)])
    cv.end(rx, 1409, 11)
    cv.save()
    from PIL import Image
    im = Image.open(path)
    im.crop((0, 45 * scale, im.width, im.height)).save(path)


if __name__ == "__main__":
    out = sys.argv[1]
    re_process(f"{out}/fig1-re-process.png")
    activation(f"{out}/fig2-activation-activity.png")
