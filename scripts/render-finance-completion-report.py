#!/usr/bin/env python3
"""Finance & Billing completion report on the Procurement Module suggestions (A4, portrait). Requires reportlab."""
from pathlib import Path
import argparse
from reportlab.lib import colors
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle
from reportlab.platypus import (BaseDocTemplate, PageTemplate, Frame, Paragraph, Spacer, Table, TableStyle, PageBreak,
                                NextPageTemplate, KeepTogether, CondPageBreak, Flowable)
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont

ap = argparse.ArgumentParser()
ap.add_argument('--output', type=Path,
                default=Path.home() / 'Downloads/Golden Cement - Procurement Suggestions - Finance Completion Report - 22 Dec 2026.pdf')
args = ap.parse_args()

W, H = A4
ML, MR, MT, MB = 50, 50, 84, 62
FW = W - ML - MR
BG = '#FAF8F2'; INK = '#1E3533'; MUTED = '#5F716D'; GOLD = '#A47730'; PALE = '#F3E8D2'; LINE = '#DDDCD1'; WHITE = '#FFFFFF'
GREEN = '#27745E'; MINT = '#E8F1EB'; BLUE = '#3C647D'; ICE = '#EAF0F5'; RED = '#A15C3C'; BLUSH = '#F8EDE5'; STRIPE = '#FCFBF7'
C = colors.HexColor

root = Path('/System/Library/Fonts/Supplemental')
for name, file in [('Body', 'Arial.ttf'), ('Bold', 'Arial Bold.ttf'), ('Ital', 'Arial Italic.ttf')]:
    pdfmetrics.registerFont(TTFont(name, str(root / file)))
pdfmetrics.registerFontFamily('Body', normal='Body', bold='Bold', italic='Ital')


def st(name, font='Body', size=9.6, lead=None, color=INK, **kw):
    return ParagraphStyle(name, fontName=font, fontSize=size, leading=lead or size * 1.42, textColor=C(color), **kw)


BODY = st('body', spaceAfter=6)
LEAD = st('lead', size=11, lead=16, color=INK, spaceAfter=8)
SMALL = st('small', size=8.4, lead=11.6, color=MUTED)
KICK = st('kick', 'Bold', 7.6, 10, GOLD, spaceAfter=3)
H1 = st('h1', 'Bold', 19, 23.5, INK, spaceAfter=7)
H2 = st('h2', 'Bold', 11.2, 14.5, INK, spaceBefore=9, spaceAfter=4)
CELL = st('cell', size=8.25, lead=11.1)
CELLB = st('cellb', 'Bold', 8.25, 11.1)
CELLM = st('cellm', size=7.7, lead=10.2, color=MUTED)
HEAD = st('head', 'Bold', 7.3, 9.5, WHITE)
GROUP = st('group', 'Bold', 7.6, 9.8, GOLD)
BUL = st('bul', size=9.6, lead=13.6, leftIndent=12, bulletIndent=0, spaceAfter=3)

SECTIONS = {}


def P(t, s=BODY): return Paragraph(t, s)


def bullets(items, s=BUL): return [Paragraph(i, s, bulletText='•') for i in items]


class Anchor(Flowable):
    """Records the page a section starts on, for the contents list on the cover."""
    def __init__(self, key): super().__init__(); self.key = key; self.width = self.height = 0
    def draw(self): SECTIONS[self.key] = self.canv.getPageNumber()


def section(n, key, kicker, title, intro=None):
    out = [CondPageBreak(170), Spacer(1, 16), Anchor(key), P(f'{n:02d}  ·  {kicker.upper()}', KICK), P(title, H1)]
    if intro: out.append(P(intro, LEAD))
    return out


def callout(title, text, accent=GREEN, fill=MINT, width=FW):
    inner = [P(title.upper(), st('ct', 'Bold', 7.6, 10, accent, spaceAfter=3)), P(text, st('cx', size=9.4, lead=13.4))]
    t = Table([[inner]], colWidths=[width])
    t.setStyle(TableStyle([('BACKGROUND', (0, 0), (-1, -1), C(fill)), ('LINEBEFORE', (0, 0), (0, -1), 3, C(accent)),
                           ('LEFTPADDING', (0, 0), (-1, -1), 12), ('RIGHTPADDING', (0, 0), (-1, -1), 12),
                           ('TOPPADDING', (0, 0), (-1, -1), 9), ('BOTTOMPADDING', (0, 0), (-1, -1), 10)]))
    return t


def table(head, rows, widths, groups=(), status_col=None, zebra=True, font=CELL, first_bold=False, pad=5):
    """rows: lists of strings; a row given as ('GROUP', text) becomes a full-width group heading."""
    data = [[P(h, HEAD) for h in head]]
    style = [('BACKGROUND', (0, 0), (-1, 0), C(INK)), ('VALIGN', (0, 0), (-1, -1), 'TOP'),
             ('LEFTPADDING', (0, 0), (-1, -1), 6), ('RIGHTPADDING', (0, 0), (-1, -1), 6),
             ('TOPPADDING', (0, 0), (-1, -1), pad), ('BOTTOMPADDING', (0, 0), (-1, -1), pad),
             ('LINEBELOW', (0, 1), (-1, -1), .5, C(LINE)), ('BOX', (0, 0), (-1, -1), .5, C(LINE))]
    k = 0
    for r in rows:
        i = len(data)
        if isinstance(r, tuple) and r[0] == 'GROUP':
            data.append([P(r[1].upper(), GROUP)] + [''] * (len(head) - 1))
            style += [('SPAN', (0, i), (-1, i)), ('BACKGROUND', (0, i), (-1, i), C(PALE)), ('TOPPADDING', (0, i), (-1, i), 6)]
            k = 0
            continue
        cells = []
        for j, v in enumerate(r):
            if status_col is not None and j == status_col:
                cells.append(P(v, st('stc', 'Bold', 7.6, 10, GREEN)))
            elif j == 0 and first_bold:
                cells.append(P(v, CELLB))
            else:
                cells.append(P(v, font))
        data.append(cells)
        if zebra and k % 2: style.append(('BACKGROUND', (0, i), (-1, i), C(STRIPE)))
        else: style.append(('BACKGROUND', (0, i), (-1, i), C(WHITE)))
        k += 1
    t = Table(data, colWidths=widths, repeatRows=1)
    t.setStyle(TableStyle(style))
    return t


def entries(rows, widths=(None, 92, 92)):
    """Journal lines: (account, debit, credit); a ('TOTAL', d, c) row is drawn bold."""
    w0 = FW - widths[1] - widths[2]
    data = [[P('ACCOUNT', HEAD), P('DEBIT (GHS)', st('hr', 'Bold', 7.3, 9.5, WHITE, alignment=2)),
             P('CREDIT (GHS)', st('hr2', 'Bold', 7.3, 9.5, WHITE, alignment=2))]]
    for a, d, c in rows:
        f = CELLB if a.startswith('<b>') else CELL
        data.append([P(a, f), P(d, st('nd', size=8.25, lead=11.1, alignment=2)), P(c, st('nc', size=8.25, lead=11.1, alignment=2))])
    t = Table(data, colWidths=[w0, widths[1], widths[2]])
    t.setStyle(TableStyle([('BACKGROUND', (0, 0), (-1, 0), C(INK)), ('BACKGROUND', (0, 1), (-1, -1), C(WHITE)),
                           ('LINEBELOW', (0, 1), (-1, -1), .5, C(LINE)), ('BOX', (0, 0), (-1, -1), .5, C(LINE)),
                           ('LEFTPADDING', (0, 0), (-1, -1), 6), ('RIGHTPADDING', (0, 0), (-1, -1), 6),
                           ('TOPPADDING', (0, 0), (-1, -1), 4), ('BOTTOMPADDING', (0, 0), (-1, -1), 4)]))
    return t


class FlowDiagram(Flowable):
    """Twelve steps, gate to bank, in three rows of four, coloured by who acts."""
    STEPS = [
        ('Book the truck', 'Procurement officer', 'Supplier deliveries', GOLD),
        ('Let it in', 'Weighbridge operator', 'Gate', BLUE),
        ('Weigh it loaded', 'Weighbridge operator', 'Entry bridge', BLUE),
        ('Confirm offload', 'Warehouse officer', 'Warehouse → Receiving', BLUE),
        ('Weigh it empty', 'Weighbridge operator', 'Exit bridge', BLUE),
        ('Receipt valued', 'Automatic', 'Dr stock / Cr GRNI', MUTED),
        ('Record invoice', 'Finance officer', 'Purchase invoices', GREEN),
        ('Approve the bill', 'Finance manager', 'Approvals: posts it', GREEN),
        ('Prepare the run', 'Finance officer', 'Payment runs', GREEN),
        ('Two signatures', 'Finance mgr + executive', 'Approvals', GREEN),
        ('Pay, Mark paid', 'Finance officer', 'Bank portal → run', GREEN),
        ('Match the bank', 'Finance officer', 'Banking', GREEN),
    ]

    def __init__(self):
        super().__init__(); self.width = FW; self.bw = 104; self.bh = 58; self.gap = (FW - 4 * self.bw) / 3; self.rowgap = 22
        self.height = 3 * self.bh + 2 * self.rowgap + 30

    def draw(self):
        c = self.canv
        top = self.height
        for i, (t, who, where, col) in enumerate(self.STEPS):
            r, k = divmod(i, 4)
            x = k * (self.bw + self.gap); y = top - r * (self.bh + self.rowgap) - self.bh
            c.setFillColor(C(WHITE)); c.setStrokeColor(C(LINE)); c.setLineWidth(.7)
            c.roundRect(x, y, self.bw, self.bh, 7, stroke=1, fill=1)
            c.setFillColor(C(col)); c.roundRect(x, y + self.bh - 4, self.bw, 4, 2, stroke=0, fill=1)
            c.circle(x + 13, y + self.bh - 18, 8, stroke=0, fill=1)
            c.setFillColor(C(WHITE)); c.setFont('Bold', 7.5); c.drawCentredString(x + 13, y + self.bh - 20.6, str(i + 1))
            c.setFillColor(C(INK)); c.setFont('Bold', 8.2); c.drawString(x + 26, y + self.bh - 21, t)
            c.setFillColor(C(MUTED)); c.setFont('Body', 7.1); c.drawString(x + 8, y + 20, who)
            c.setFillColor(C(col if col != MUTED else INK)); c.setFont('Bold', 7.1); c.drawString(x + 8, y + 9, where)
            c.setStrokeColor(C(GOLD)); c.setFillColor(C(GOLD)); c.setLineWidth(1.2)
            if k < 3 and i < 11:
                ax = x + self.bw + 3; bx = x + self.bw + self.gap - 3; ay = y + self.bh / 2
                c.line(ax, ay, bx - 4, ay)
                p = c.beginPath(); p.moveTo(bx, ay); p.lineTo(bx - 5, ay + 3); p.lineTo(bx - 5, ay - 3); p.close(); c.drawPath(p, stroke=0, fill=1)
            elif k == 3 and i < 11:
                sx = x + self.bw / 2; sy = y - 3; ny = y - self.rowgap / 2; ex = self.bw / 2; ey = y - self.rowgap + 3
                c.line(sx, sy, sx, ny); c.line(sx, ny, ex, ny); c.line(ex, ny, ex, ey + 4)
                p = c.beginPath(); p.moveTo(ex, ey); p.lineTo(ex - 3, ey + 5); p.lineTo(ex + 3, ey + 5); p.close(); c.drawPath(p, stroke=0, fill=1)
        lx = 0; ly = 4
        for col, lab in [(GOLD, 'Procurement'), (BLUE, 'Plant: gate, weighbridge, warehouse'), (MUTED, 'Automatic'), (GREEN, 'Finance')]:
            c.setFillColor(C(col)); c.roundRect(lx, ly, 18, 6, 2, stroke=0, fill=1)
            c.setFillColor(C(MUTED)); c.setFont('Body', 7.4); c.drawString(lx + 23, ly, lab)
            lx += 30 + c.stringWidth(lab, 'Body', 7.4) + 14


# ---------------------------------------------------------------- page furniture
TOTAL = [0]


def cover(c, doc):
    c.saveState()
    c.setFillColor(C(BG)); c.rect(0, 0, W, H, fill=1, stroke=0)
    c.setFillColor(C(INK)); c.setFont('Bold', 8.2); c.drawString(ML, H - 46, 'GOLDEN CEMENT  /  SMARTPROSYS')
    c.setFillColor(C(MUTED)); c.drawRightString(W - MR, H - 46, 'COMPLETION REPORT  •  22 DECEMBER 2026')
    c.setStrokeColor(C(GOLD)); c.setLineWidth(1); c.line(ML, H - 56, W - MR, H - 56)
    y = H - 150
    c.setFillColor(C(GOLD)); c.setFont('Bold', 8.6); c.drawString(ML, y, 'FINANCE & BILLING   •   PROCUREMENT MODULE SUGGESTIONS')
    t = Paragraph('Purchase-to-pay: the Finance side is complete', st('ct', 'Bold', 31, 36, INK))
    _, h = t.wrap(FW - 20, 200); t.drawOn(c, ML, y - 14 - h); y = y - 14 - h
    s = Paragraph('What Finance &amp; Billing built from the Procurement Module suggestions presented on 19 December 2026, '
                  'how each part works, and the proof that it works from the gate to the bank.', st('cs', size=12.5, lead=17.5, color=MUTED))
    _, h = s.wrap(FW - 40, 200); s.drawOn(c, ML, y - 12 - h); y = y - 12 - h - 30
    tiles = [('12', 'steps from the gate to the bank, all connected'), ('11', 'new finance reports'),
             ('2', 'signatures on every payment run'), ('340', 'automated tests passing')]
    tw = (FW - 3 * 10) / 4
    for i, (n, lab) in enumerate(tiles):
        x = ML + i * (tw + 10)
        c.setFillColor(C(WHITE)); c.setStrokeColor(C(LINE)); c.setLineWidth(.7); c.roundRect(x, y - 78, tw, 78, 8, stroke=1, fill=1)
        c.setFillColor(C(GOLD)); c.setFont('Bold', 26); c.drawString(x + 12, y - 38, n)
        p = Paragraph(lab, st('tl', size=8.4, lead=10.8, color=MUTED)); _, ph = p.wrap(tw - 22, 40); p.drawOn(c, x + 12, y - 48 - ph)
    y -= 100
    box_h = 74
    c.setFillColor(C(MINT)); c.roundRect(ML, y - box_h, FW, box_h, 6, stroke=0, fill=1)
    c.setFillColor(C(GREEN)); c.rect(ML, y - box_h, 3.5, box_h, stroke=0, fill=1)
    c.setFont('Bold', 7.8); c.drawString(ML + 16, y - 18, 'STATUS ON 22 DECEMBER 2026')
    p = Paragraph('Everything in the document that belongs to Finance &amp; Billing is built and tested, together with the weighbridge '
                  'and warehouse steps for bulk materials. It runs on the development system now and reaches the team test site '
                  'with the next release.', st('cb', size=9.6, lead=13.4))
    _, ph = p.wrap(FW - 32, 60); p.drawOn(c, ML + 16, y - 25 - ph)
    y -= box_h + 30
    c.setFillColor(C(INK)); c.setFont('Bold', 8.2); c.drawString(ML, y, 'INSIDE')
    c.setStrokeColor(C(LINE)); c.setLineWidth(.6); c.line(ML, y - 6, W - MR, y - 6)
    y -= 22
    half = (len(CONTENTS) + 1) // 2
    for i, (key, title) in enumerate(CONTENTS):
        col, row = divmod(i, half)
        x = ML + col * (FW / 2 + 6); yy = y - row * 17
        c.setFillColor(C(GOLD)); c.setFont('Bold', 8.6); c.drawString(x, yy, f'{i + 1:02d}')
        c.setFillColor(C(INK)); c.setFont('Body', 8.9); c.drawString(x + 20, yy, title)
        if key in SECTIONS:
            c.setFillColor(C(MUTED)); c.setFont('Bold', 8.6); c.drawRightString(x + FW / 2 - 14, yy, str(SECTIONS[key]))
    c.setFillColor(C(MUTED)); c.setFont('Body', 7.8)
    c.drawString(ML, 44, 'Prepared by Finance & Billing for the Golden Cement project team: finance, procurement, operations and management.')
    c.setStrokeColor(C(LINE)); c.line(ML, 58, W - MR, 58)
    c.restoreState()


def later(c, doc):
    c.saveState()
    c.setFillColor(C(BG)); c.rect(0, 0, W, H, fill=1, stroke=0)
    c.setFillColor(C(INK)); c.setFont('Bold', 7.6); c.drawString(ML, H - 42, 'GOLDEN CEMENT  /  SMARTPROSYS')
    c.setFillColor(C(MUTED)); c.drawRightString(W - MR, H - 42, 'FINANCE COMPLETION REPORT  •  22 DECEMBER 2026')
    c.setStrokeColor(C(GOLD)); c.setLineWidth(.9); c.line(ML, H - 51, W - MR, H - 51)
    c.setStrokeColor(C(LINE)); c.setLineWidth(.6); c.line(ML, 44, W - MR, 44)
    c.setFillColor(C(MUTED)); c.setFont('Bold', 7.1); c.drawString(ML, 31, 'PROCUREMENT SUGGESTIONS  |  FINANCE & BILLING COMPLETION REPORT')
    c.setFillColor(C(GOLD)); c.setFont('Bold', 8.2)
    c.drawRightString(W - MR, 30, f'{doc.page:02d} / {TOTAL[0]:02d}' if TOTAL[0] else f'{doc.page:02d}')
    c.restoreState()


CONTENTS = [('summary', 'Summary'), ('flow', 'The flow, gate to bank'), ('coverage', 'Coverage, stage by stage'),
            ('tax', 'Supplier tax and withholding'), ('landed', 'Imports and landed cost'), ('entries', 'Automatic accounting entries'),
            ('reports', 'Reports'), ('example', 'Worked example: one gypsum truck'), ('differences', 'Where the system differs, and why'),
            ('outside', 'Outside Finance: procurement and stores'), ('testing', 'Testing, status and go-live'), ('glossary', 'Terms used')]


def story():
    s = [Spacer(1, 1), NextPageTemplate('body'), PageBreak()]

    # 01 summary
    s += section(1, 'summary', 'Summary', 'Everything on the Finance side is in place',
                 'The Smart Prosys presentation on 19 December 2026 set out how buying should run at Golden Cement, from the truck at the gate '
                 'to the month-end close. This report covers every part of that document that belongs to Finance &amp; Billing, and the weighbridge '
                 'and warehouse steps for bulk materials, which we also run. All of them are built, tested and connected to each other.')
    s += bullets([
        '<b>Every supplier invoice is checked before it posts.</b> It is matched to its order and receipt, held if price or quantity is out, '
        'and posts only when the finance manager approves it. There is no way around that approval.',
        '<b>Goods are owed for as soon as they arrive.</b> Store deliveries and weighed bulk loads are valued at the order price and accrued '
        'in GRNI the day they are received.',
        '<b>Bulk loads are weighed loaded, offloaded, then weighed empty.</b> The warehouse confirms each offload (or refuses the load) before '
        'the exit bridge will take the empty weight.',
        '<b>Supplier tax is controlled.</b> Exemption certificates carry a number, an expiry date and the document; withholding comes back by itself '
        'when a certificate expires; import relief, a supplier’s own rate and service-only withholding are supported.',
        '<b>Payments need two signatures</b>, the finance manager’s and the executive’s, and Banking matches each transfer to the bank statement.',
        '<b>Month-end checks</b> cover GRNI ageing, the payables tie-out, bank and tax reconciliation, and closing purchase price variance.',
        '<b>It was proved end to end</b> with a real gypsum delivery on 22 December, from the gate to the payment (section 8).'])
    s.append(Spacer(1, 8))
    s.append(callout('What this report does not cover',
                     'Some receiving controls in the document belong to Procurement and stores, such as a stores manager approving each receipt, '
                     'blind counts and quarantine. They are listed in section 10 so everyone can see where the line is.', GOLD, PALE))

    # 02 flow
    s += [PageBreak()] + section(2, 'flow', 'How it runs', 'The flow, gate to bank',
                                 'A bulk delivery takes twelve steps from booking to bank. Each step unlocks the next; nobody has to re-type what an earlier step recorded.')
    s.append(FlowDiagram())
    s.append(Spacer(1, 12))
    s.append(table(['#', 'WHO', 'WHERE', 'WHAT HAPPENS'], [
        ['1', 'Procurement officer', 'Procurement → Supplier deliveries', 'Books the truck on an issued order line that still has quantity to come.'],
        ['2', 'Weighbridge operator', 'Plant operations → Gate', 'Lets the truck in on its booking. An unbooked, early or late truck needs an approved exception.'],
        ['3', 'Weighbridge operator', 'Weighbridge (entry) or Manual entry', 'Takes the loaded weight. In Manual entry the truck number fills in the supplier, material and driver from the booking.'],
        ['4', 'Warehouse officer', 'Warehouse → Receiving → To offload', 'Checks the load against the waybill and presses Mark as offloaded with the bay, or Refuse load with the reason.'],
        ['5', 'Weighbridge operator', 'Weighbridge (exit)', 'Takes the empty weight once the offload is confirmed. Net weight = loaded − empty.'],
        ['6', 'Automatic', 'Payables → Goods received', 'The receipt is made on the order line and valued at tonnes × order price: Dr raw materials, Cr GRNI.'],
        ['7', 'Finance officer', 'Payables → Purchase invoices', 'Records the supplier’s invoice with its scan. A match creates the bill as Pending approval; a mismatch goes On hold.'],
        ['8', 'Finance manager', 'Finance → Approvals', 'Approves the bill, which posts it, or rejects it with a note.'],
        ['9', 'Finance officer', 'Payables → Payment runs', 'Prepares a run of bills due and submits it.'],
        ['10', 'Finance manager, then executive', 'Finance → Approvals', 'Two different people sign the run. The person who prepared it cannot sign it.'],
        ['11', 'Finance officer', 'Bank portal, then Payment runs', 'Sends the transfer in the bank’s portal, then presses Mark paid with the bank reference.'],
        ['12', 'Finance officer', 'Finance → Banking', 'Imports the statement and confirms the suggested match for the transfer.'],
    ], [22, 96, 132, FW - 250], first_bold=False, font=st('cf', size=7.9, lead=10.4), pad=3.6))

    # 03 coverage
    s += section(3, 'coverage', 'Coverage, stage by stage', 'What the document asked, and what the system does',
                                 'Each row is a requirement from the document that falls to Finance &amp; Billing or to the weighbridge and warehouse. Every one is done.')
    D = 'Done'
    s.append(table(['THE DOCUMENT ASKS', 'WHAT THE SYSTEM DOES', 'WHERE', ''], [
        ('GROUP', 'Stage 1 · Gate entry and weighing (bulk materials)'),
        ['Check the delivery against an open PO; turn away unscheduled trucks',
         'A supplier truck is booked on an issued order line with quantity left. The gate admits it only on that booking; unbooked, early or late trucks need an approved exception.',
         'Supplier deliveries; Gate', D],
        ['Bulk: weigh loaded (gross), offload, weigh empty (tare), work out the net',
         'The entry bridge takes the loaded weight first. The exit bridge stays locked until the warehouse confirms the offload, then takes the empty weight and works out the net.',
         'Weighbridge; Manual entry; Warehouse', D],
        ['Reject off-spec loads; document what was rejected',
         'Refuse load, with the reason. The truck leaves loaded, its booking shows Refused, nothing is received or valued, and the order still expects the full quantity.',
         'Warehouse → Receiving', D],
        ('GROUP', 'Stage 2 · Goods received and the GRNI accrual'),
        ['GL #1 when goods are received: Dr inventory, Cr GRNI; the supplier is not credited yet',
         'Store deliveries and weighed loads on a priced order are valued at the order price and accrued at once, dated the day received. The supplier’s account is untouched until the invoice.',
         'Automatic; Goods received', D],
        ['Weighbridge ticket on the receipt',
         'Each weighed load becomes receipt GRN-<i>ticket no</i>, linked to its ticket (loaded, empty and net weights), order line and truck visit.',
         'Goods received', D],
        ('GROUP', 'Stage 3 · Supplier invoice capture'),
        ['Enter the invoice and link it to the PO and GRN',
         'Invoice lines cite the receipt and material. An invoice recorded from Procurement brings its order, receipts and material codes into the bill.',
         'Purchase invoices; Supplier bills', D],
        ['Attach the scanned invoice, waybill and weighbridge ticket',
         'Each bill has an invoice pack: PDF, JPEG or PNG up to 3 MB. The approver sees whether the invoice copy is attached. Files can be removed only while a bill is a draft or on hold.',
         'The bill', D],
        ['Duplicate check on supplier + invoice number',
         'A second bill with the same supplier invoice number is refused. The number can be used again only after the first is voided or rejected.',
         'Automatic', D],
        ['Check the supplier’s bank details, TIN and tax status',
         'Warnings at bill entry and in the approval when the TIN or bank / mobile money details are missing, or an exemption has expired or is about to. Recording in Procurement requires the TIN.',
         'Supplier bills; Approvals', D],
        ('GROUP', 'Stage 4 · Three-way match and the variance gate'),
        ['PO vs receipt vs invoice: quantity within what was received; price within ±1–2%',
         'A bill can’t take more than was received and not yet billed or returned. The price may differ from the receipt by the tolerance, 1% unless the finance manager changes it.',
         'Settings → Payables', D],
        ['Outside tolerance → ON_HOLD; payment blocked',
         'The bill goes On hold with the reason. A held bill can’t be approved, posted or put in a payment run.',
         'Supplier bills; Purchase invoices', D],
        ['Resolve with a credit note, a revised invoice or a PO amendment',
         'All three: void it for the corrected invoice, record the supplier’s credit note, or the finance manager records the PO amendment reference. The bill then goes for approval as normal.',
         'The held bill', D],
        ('GROUP', 'Stage 5 · Posting'),
        ['Finance manager approves every invoice; the post is automatic',
         'Every supplier bill, entered in Finance or recorded in Procurement, waits as Pending approval. The finance manager’s approval posts it; no setting skips it. From GHS 50,000 the approver confirms it’s them first.',
         'Finance → Approvals', D],
        ['Dr GRNI + input VAT ± PPV; Cr AP control and the supplier’s sub-ledger',
         'One entry clears GRNI at the receipt cost, books recoverable VAT, NHIL and GETFund, puts price differences to PPV and exchange-rate differences to FX gain/loss, and credits trade payables and the supplier together.',
         'Automatic', D],
        ['Block manual journals to the AP control account',
         'Refused outright. Trade payables moves only through bills, credit notes, advances and payments.',
         'Accounting → Journals', D],
        ('GROUP', 'Stage 6 · Payment run and settlement'),
        ['Select the invoices due for payment',
         'A run picks up posted bills due by the chosen date; bills can also be ticked by hand.',
         'Payment runs', D],
        ['No open holds, debit notes or unapplied advances',
         'Held bills and bills with a pending credit note can’t be added. Unapplied supplier advances are flagged in the run, its details and the approval.',
         'Payment runs; Approvals', D],
        ['Dual-signatory release',
         'Two different people sign every run: the finance manager, then the executive.',
         'Finance → Approvals', D],
        ['Dr AP, Cr bank',
         'Mark paid with the bank reference posts Dr trade payables, Cr bank (net paid) and Cr WHT payable. The bill shows where it stands in its run at every step.',
         'Payment runs; Supplier bills', D],
        ('GROUP', 'Stage 7 · Month-end reconciliation and controls'),
        ['GRNI ageing: receipts over 30 days with no invoice',
         'Goods received not invoiced report: 0–30, 31–60 and over 60 days. Month close warns on GRNI older than 30 days.',
         'Reports; Month close', D],
        ['AP sub-ledger to GL tie-out',
         'Payables tie-out compares supplier balances, advances and GRNI with their ledger accounts. Differences over GHS 1.00 are flagged at month close.',
         'Reports; Month close', D],
        ['Bank reconciliation of supplier payments',
         'Banking matches money-out lines to payments and advances, and lists every payment not yet seen on a statement, newest first (details in section 7).',
         'Finance → Banking', D],
        ['Tax reconciliation: input VAT and WHT against the GRA returns',
         'Tax reconciliation compares the VAT, NHIL, GETFund and withholding accounts with their schedules. Differences over GHS 1.00 are flagged.',
         'Reports', D],
        ['PPV close-out to COGS, or split with inventory (IAS 2)',
         'The finance manager closes the month’s PPV, entering the share for stock still held; the rest goes to cost of sales, dated the month end.',
         'Goods received → Close variance', D],
        ('GROUP', 'Returns, advances and part deliveries'),
        ['Return before invoicing: Dr GRNI, Cr inventory',
         'Record return on the receipt, up to what is neither billed nor returned, with the reason.',
         'Goods received', D],
        ['Debit note after invoicing',
         'The supplier’s credit note is recorded on the posted bill and approved by the finance manager. It reduces what is owed and reverses the cost and tax.',
         'The bill; Advances and credits', D],
        ['Supplier advances, then Apply advance on the invoice',
         'Request advance → finance manager approves → paid with its bank reference (Dr advances to suppliers, Cr bank). Applied from the bill, same supplier and currency.',
         'Advances and credits', D],
        ['1 PO → many GRNs → many invoices → many payments',
         'Each truck gets its own receipt, each invoice covers what was received, and bills can be part paid. The order shows what is still to come.',
         'Throughout', D],
    ], [128, 228, 92, FW - 448], status_col=3))
    s.append(Spacer(1, 6))
    s.append(P('The supplier tax profile, the tax table and the landed cost module are covered in sections 4 and 5; the reports in section 7.', SMALL))

    # 04 tax
    s += section(4, 'tax', 'Supplier tax and withholding', 'Supplier tax and withholding',
                 'The document asks for the withholding controls to sit on each supplier and be editable only by the finance manager. They are, under '
                 'Payables → Suppliers → Edit → Tax and compliance.')
    s.append(table(['THE DOCUMENT’S FIELD', 'IN THE SYSTEM', ''], [
        ['wht_exempt', 'Exempt, backed by a GRA exemption certificate.', D],
        ['wht_rate', 'Comes from the supplier’s withholding type: goods 3%, works 5%, resident services 7.5%, non-resident services or works 20%, '
                     'non-resident imported goods 0%. The finance manager can also set the supplier’s own rate (0–30%).', D],
        ['exemption_cert_no', 'Required when the supplier is exempt.', D],
        ['exemption_expiry_date', 'Required. Bills dated after it are no longer covered.', D],
        ['attachment', 'The certificate itself: PDF, JPEG or PNG up to 3 MB, stored privately with the supplier.', D],
        ['Finance manager only; AP read-only', 'Only the finance manager edits the tax details. AP keeps contact and payment details up to date.', D],
        ['Automatic expiry safeguard', 'While the certificate is valid nothing is withheld. After the expiry date the rate applies again by itself, '
                                       'and bill entry warns when a certificate is about to expire.', D],
    ], [130, FW - 178, 48], status_col=2, first_bold=True))
    s.append(KeepTogether([P('How the document’s purchase categories are set up', H2), table(['PURCHASE', 'VAT, NHIL, GETFUND', 'WITHHOLDING', 'SET UP AS'], [
        ['Imported clinker, gypsum, limestone', 'Standard 20%; or Import relief (0%) with the GRA licence number', '0%', 'Supplier type: non-resident goods. Relief chosen per bill line; the VAT return lists relieved imports with their licences.'],
        ['Local clinker, limestone', 'Standard 20%', '3% unless a valid exemption', 'Supplier type: resident goods; exemption on the profile.'],
        ['Imported spare parts', 'Standard 20%; duty and levies through landed cost', '0%', 'Supplier type: non-resident goods; duty capitalised as landed cost.'],
        ['Local clearing, haulage, services', 'Standard 20%', '7.5% on the service fee only', 'Supplier type: resident services. Untick Withhold on lines for duties the agent passes on.'],
    ], [112, 120, 82, FW - 314], first_bold=True)]))

    # 05 landed cost
    s += section(5, 'landed', 'Imports and landed cost', 'Imports and landed cost',
                 'Freight, duty, clearing and haulage are added to the goods they belong to, so stock carries its full cost.')
    s += bullets([
        '<b>Linking:</b> each cost is a landed-cost line on the agent’s or carrier’s bill, linked to the original receipts.',
        '<b>Spreading:</b> by value (duty, insurance), by weight (freight and haulage for bulk clinker or limestone) or by quantity (per-unit handling).',
        '<b>Stock already used:</b> at posting, the cost is split by the stock on hand. The share still in store goes to inventory; the share already used goes to cost of sales. '
        'For example, GHS 1,000 on a material that is 40% still in store puts GHS 400 into inventory and GHS 600 into cost of sales.',
        '<b>Kept out:</b> recoverable VAT stays separate, and abnormal demurrage goes straight to expense (account 6410).',
        '<b>Foreign supplier invoice:</b> it clears GRNI at the receipt cost; the exchange-rate difference goes to FX gain/loss.',
        '<b>Reporting:</b> the Landed cost report shows the basis, the receipts and the amount added to each.'])

    # 06 entries
    s += section(6, 'entries', 'Automatic accounting entries', 'Automatic accounting entries',
                 'Every entry below is posted by the system at the moment shown. No one types a journal for any of them.')
    s.append(table(['WHEN', 'DEBIT', 'CREDIT'], [
        ['Goods received (store delivery or weighed load on a priced order)', 'Raw materials / inventory', 'GRNI'],
        ['Finance manager approves a supplier bill', 'GRNI (receipt cost); input VAT, NHIL, GETFund; PPV or FX loss if dearer', 'Trade payables (supplier); PPV or FX gain if cheaper'],
        ['Landed-cost bill approved', 'Inventory (share in store); cost of sales (share used); input tax', 'Trade payables (agent or carrier)'],
        ['Supplier credit note approved', 'Trade payables', 'Cost / PPV; input tax reversed'],
        ['Goods returned before invoicing', 'GRNI', 'Inventory'],
        ['Supplier advance paid', 'Advances to suppliers', 'Bank'],
        ['Advance applied to a bill', 'Trade payables', 'Advances to suppliers (± FX)'],
        ['Payment marked paid', 'Trade payables', 'Bank (net paid); WHT payable'],
        ['PPV closed at month end', 'Cost of sales and inventory share (unfavourable)', 'PPV (unfavourable); reversed if favourable'],
    ], [170, (FW - 170) / 2, (FW - 170) / 2], first_bold=True))
    s.append(Spacer(1, 6))
    s.append(P('New ledger accounts: 1150 Advances to suppliers, 5050 Purchase price variance and 6410 Demurrage and abnormal import costs.', SMALL))

    # 07 reports
    s += section(7, 'reports', 'Reports', 'Reports',
                 'All finance reports are under Finance → Reports, with print and CSV / Excel export. Eleven are new.')
    s.append(table(['THE DOCUMENT’S REPORT', 'IN THE SYSTEM', 'OWNER'], [
        ['Open purchase orders', 'Procurement’s Open orders report.', 'Procurement'],
        ['GRN register', 'Procurement’s Deliveries report (shows net weight; see section 10).', 'Procurement'],
        ['Goods received not invoiced', '<b>Goods received not invoiced</b>: 0–30, 31–60, over 60 days, tied to the GRNI account.', 'Finance · new'],
        ['Invoice discrepancy / hold report', '<b>Bills on hold</b>, with the reason and how each was resolved. Procurement has its own Invoices on hold.', 'Finance · new'],
        ['Purchase price variance', '<b>Purchase price variance</b>: order cost against bill cost, with the exchange difference apart.', 'Finance · new'],
        ['Landed cost allocation', '<b>Landed cost</b>: basis, receipts and the amount added to each.', 'Finance · new'],
        ['Vendor prepayments / open advances', '<b>Supplier advances</b>: paid, applied and still outstanding.', 'Finance · new'],
        ['Aged payables and vendor statement', 'Aged payables (not yet due, 1–30, 31–60, 61–90, over 90 days) and <b>Supplier statement</b> with a running balance.', 'Finance · statement new'],
        ['Input VAT and WHT schedule', 'VAT, NHIL and GETFund return; <b>Withholding tax withheld</b>; <b>Withholding exemptions</b> with expiry alerts.', 'Finance · two new'],
        ['Not in the document', '<b>Payables tie-out</b>, <b>Tax reconciliation</b> and <b>Outstanding supplier payments</b>, for the month-end checks.', 'Finance · new'],
    ], [138, FW - 226, 88], first_bold=True))
    s.append(KeepTogether([P('Bank matching for supplier payments', H2),
    P('When a statement is imported in Finance → Banking, each money-out line is put forward against a payment or advance already marked paid:'),
    table(['THE LINE CARRIES', 'CONFIDENCE', 'CONFIRMED'], [
        ['The bank reference given at Mark paid', '98%', 'With the others, by Confirm strong matches'],
        ['The payment run or advance number', '90%', 'With the others, by Confirm strong matches'],
        ['The supplier’s name and the exact amount', '80%', 'One by one'],
        ['Only the exact amount, the only such payment within 3 days', '60%', 'One by one'],
    ], [230, 70, FW - 300]), Spacer(1, 4),
    P('A line can be matched to several payments if they add up exactly; a payment can be matched only once, and matching never posts it a '
      'second time. “Paid, not yet on a statement” lists every supplier payment still waiting, newest first.', SMALL)]))

    # 08 worked example
    s += section(8, 'example', 'Proof', 'Worked example: one gypsum truck, gate to payment',
                                 'On 22 December 2026 a real delivery was taken through every step on the development system. The figures below are from that run.')
    s.append(table(['STEP', 'WHAT HAPPENED'], [
        ['Order', 'PO-2026-000009 to Accra Power &amp; Compressor Services Ltd: 150 t of gypsum at GHS 2,400 per tonne (GHS 432,000).'],
        ['Gate and entry bridge', 'Truck GR 7382-11 let in on its booking and weighed loaded: 67,900 kg. Ticket WBM-2026-000011.'],
        ['Warehouse', 'Offload into the gypsum bay confirmed by the warehouse officer at 11:45 GMT. Until then the exit bridge would not take the empty weight.'],
        ['Exit bridge', 'Weighed empty: 15,987 kg. Net 51,913 kg (51.913 t).'],
        ['Receipt', 'GRN-WBM-2026-000011, valued at 51.913 t × GHS 2,400 = GHS 124,591.20 and accrued at once.'],
        ['Invoice', 'Supplier invoice 577t7890 recorded and matched to the receipt: bill SB-2026-000021, GHS 149,509.44, due 21 January 2027.*'],
        ['Payment run', 'PR-2026-000004 signed by the finance manager, then the executive.'],
        ['Paid', 'Marked paid at 12:39 GMT with bank reference 00948342. The bill shows Paid and the run Completed.'],
        ['Bank', 'When the statement arrives, Banking puts the line carrying 00948342 forward at 98% for the finance officer to confirm.'],
    ], [96, FW - 96], first_bold=True))
    s.append(Spacer(1, 4))
    s.append(P('* This run happened before the rule that every invoice waits for the finance manager was switched back on that afternoon. '
               'Recorded today, the same bill would wait in Finance → Approvals and post when approved, with exactly the entry below.', SMALL))
    s.append(KeepTogether([P('Receipt: GRN-WBM-2026-000011', H2), entries([('Raw materials inventory', '124,591.20', ''), ('GRNI', '', '124,591.20')])]))
    s.append(KeepTogether([P('Bill: SB-2026-000021', H2), entries([('GRNI', '124,591.20', ''), ('Input VAT', '18,688.68', ''), ('Input NHIL', '3,114.78', ''), ('Input GETFund', '3,114.78', ''),
                      ('Trade payables: Accra Power &amp; Compressor Services Ltd', '', '149,509.44'),
                      ('<b>Total</b>', '<b>149,509.44</b>', '<b>149,509.44</b>')])]))
    s.append(KeepTogether([P('Payment: PR-2026-000004, reference 00948342', H2), entries([('Trade payables: Accra Power &amp; Compressor Services Ltd', '149,509.44', ''), ('Bank: operating account (GHS)', '', '145,771.70'),
                      ('WHT payable (3% of GHS 124,591.20, for GRA)', '', '3,737.74'), ('<b>Total</b>', '<b>149,509.44</b>', '<b>149,509.44</b>')])]))
    s.append(Spacer(1, 6))
    s.append(P('GRNI for this load is back to zero, the supplier is paid in full, and the 3,737.74 withheld stays in WHT payable until it is paid to GRA with the monthly return.', SMALL))

    # 09 differences
    s += section(9, 'differences', 'Deliberate choices', 'Where the system differs from the document, and why',
                 'These are the only places where the system does something other than what the document says. Each was chosen on purpose.')
    s.append(table(['THE DOCUMENT SAYS', 'THE SYSTEM DOES', 'WHY'], [
        ['Credit WHT payable when the bill posts', 'Credits WHT payable when the supplier is paid. The bill shows the withholding it will take.',
         'GRA requires tax to be withheld when the payment is made, and an advance or credit note can change the amount before then.'],
        ['No unapplied advances before a payment run', 'Flags them in the run, its details and the approval, instead of blocking the supplier.',
         'An advance may be meant for a later invoice; Finance decides, and the warning makes sure nobody misses it.'],
        ['Price tolerance of ±1–2%', 'One tolerance, 1% unless the finance manager changes it.', 'A single figure is easier to control; it can be set to 2%.'],
        ['Portion of landed cost already consumed goes to COGS', 'Splits by the stock on hand when the cost posts, not lot by lot.',
         'The warehouse doesn’t track consumption per receipt yet (section 10).'],
        ['Release the payment', 'The transfer is made in the bank’s own portal; Mark paid records it with the bank reference.',
         'There is no live bank connection. Matching the statement confirms the money really left.'],
    ], [128, 180, FW - 308], first_bold=True))

    # 10 outside
    sec = section(10, 'outside', 'Outside Finance', 'What stays with Procurement and stores',
                 'These items in the document are part of receiving and stock-keeping, which Procurement and stores own. They are not built yet; '
                 'they are listed so the boundary is clear.')
    s.append(KeepTogether(sec[1:] + [table(['#', 'NOT YET IN PLACE', 'OWNER'], [
        ['1', 'A stores manager approving each receipt: today a receipt counts, and is accrued, as soon as it is entered.', 'Stores'],
        ['2', 'Blind counts: the order quantity is shown while store deliveries are counted.', 'Stores'],
        ['3', 'A quarantine status for failed quality checks, and a bin location on store receipts (bulk loads already record their bay).', 'Stores / quality'],
        ['4', 'An over-delivery allowance with a procurement override: anything over the order is always refused.', 'Procurement'],
        ['5', 'Loaded and empty weights in the receipt register (it shows the net).', 'Procurement'],
        ['6', 'Only the Procurement Manager closing an order early: any procurement officer can, with a reason.', 'Procurement'],
        ['7', 'Warehouse stock quantities and average cost following landed cost and returns (the ledger already does).', 'Inventory'],
    ], [22, FW - 122, 100])]))

    # 11 testing
    s += section(11, 'testing', 'Testing and status', 'Testing, status and go-live')
    s += bullets([
        '<b>Automated tests:</b> all 340 API tests pass after the last change on 22 December, including 24 payables-controls tests and 21 '
        'procurement-to-finance tests. One of them follows a raw-material delivery through both weights, the offload, GRNI, the finance manager’s approval, '
        'the two-signature payment run and the bank match.',
        '<b>Web:</b> the type check is clean and all 193 web unit tests pass. Browser tests cover the gate and both weighbridges; the warehouse offload, '
        'supplier bills, payment runs and Banking screens were also checked in the browser on the development system.',
        '<b>Live run:</b> the gypsum delivery in section 8, on the development system.',
        '<b>Database updates:</b> V87, V88 and V90 to V94 add the new accounts, holds, credit notes, advances, returns, supplier certificates, '
        'invoice packs, bank matches, supplier delivery bookings, supplier withholding rates, import relief and offload confirmation.'])
    s.append(Spacer(1, 4))
    s.append(callout('Status',
                     'Complete and tested on the development system. It reaches the team test site with the next release, together with Procurement’s latest work.'))
    s.append(P('Before it goes live', H2))
    s += bullets([
        'Review supplier exemptions: an exemption saved before this work may have no expiry date and stays valid until the finance manager adds one.',
        'Give the executive role to the person who will co-sign payment runs. The GM sign-in does not have it automatically.',
        'Confirm the price tolerance (1%) in Finance → Settings → Payables.',
        'Check runs already waiting for approval: they keep the signatures they were submitted with.',
        'On the first live delivery, take one truck through every step and check GRNI, payables and advances tie out.'])

    # 12 glossary
    sec = section(12, 'glossary', 'Terms', 'Terms used')
    s.append(KeepTogether(sec[1:] + [table(['TERM', 'MEANING'], [
        ['GRN', 'Goods received note: the record that goods arrived and were accepted.'],
        ['GRNI', 'Goods received not invoiced: what the company owes for goods received whose invoice hasn’t posted yet.'],
        ['PPV', 'Purchase price variance: the difference between the order price and the invoice price.'],
        ['WHT', 'Withholding tax: kept back from a supplier’s payment and paid to GRA.'],
        ['Trade payables', 'What the company owes suppliers (the AP control account); each supplier’s share is their sub-ledger.'],
        ['Tie-out', 'Checking that a list of records adds up to its ledger account.'],
        ['Landed cost', 'Freight, duty, clearing and haulage added to the cost of the goods they bring in.'],
        ['Payment run', 'A batch of bills paid together after two signatures.'],
    ], [90, FW - 90], first_bold=True)]))
    return s


def build(path):
    doc = BaseDocTemplate(str(path), pagesize=A4, leftMargin=ML, rightMargin=MR, topMargin=MT, bottomMargin=MB,
                          title='Procurement suggestions: Finance & Billing completion report', author='MadsoftTech',
                          subject='What Finance & Billing built from the Procurement Module suggestions of 19 December 2026. 22 December 2026.',
                          creator='Golden Cement project documentation')
    frame = Frame(ML, MB, FW, H - MT - MB, id='f', leftPadding=0, rightPadding=0, topPadding=0, bottomPadding=0)
    doc.addPageTemplates([PageTemplate('cover', [frame], onPage=cover), PageTemplate('body', [frame], onPage=later)])
    doc.build(story())
    return doc.page


TOTAL[0] = build(args.output)       # first pass: learn the page count and section pages
TOTAL[0] = build(args.output)       # second pass: draw them
print(args.output, TOTAL[0], 'pages', SECTIONS)
