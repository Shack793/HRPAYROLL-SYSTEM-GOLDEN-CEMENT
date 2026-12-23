#!/usr/bin/env python3
"""Finance & Billing completion report on the Sales Module suggestions (A4, portrait). Requires reportlab."""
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
                default=Path.home() / 'Downloads/Golden Cement - Sales Module Suggestions - Finance Completion Report - 23 Dec 2026.pdf')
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


def status_colour(v):
    for k, col in (('Built', GREEN), ('Matches', GREEN), ('New', GREEN), ('Updated', GREEN), ('In place', BLUE),
                   ('Waiting', GOLD), ('Differs', RED), ('Open', RED)):
        if v.startswith(k):
            return col
    return INK


def table(head, rows, widths, groups=(), status_col=None, zebra=True, font=CELL, first_bold=False, pad=5, cols=None):
    """rows: lists of strings; a row given as ('GROUP', text) becomes a full-width group heading."""
    n = len(head) if head else cols
    data = [[P(h, HEAD) for h in head]] if head else []
    style = ([('BACKGROUND', (0, 0), (-1, 0), C(INK))] if head else []) + [('VALIGN', (0, 0), (-1, -1), 'TOP'),
             ('LEFTPADDING', (0, 0), (-1, -1), 6), ('RIGHTPADDING', (0, 0), (-1, -1), 6),
             ('TOPPADDING', (0, 0), (-1, -1), pad), ('BOTTOMPADDING', (0, 0), (-1, -1), pad),
             ('LINEBELOW', (0, 1 if head else 0), (-1, -1), .5, C(LINE)), ('BOX', (0, 0), (-1, -1), .5, C(LINE))]
    k = 0
    for r in rows:
        i = len(data)
        if isinstance(r, tuple) and r[0] == 'GROUP':
            data.append([P(r[1].upper(), GROUP)] + [''] * (n - 1))
            style += [('SPAN', (0, i), (-1, i)), ('BACKGROUND', (0, i), (-1, i), C(PALE)), ('TOPPADDING', (0, i), (-1, i), 6)]
            k = 0
            continue
        cells = []
        for j, v in enumerate(r):
            if status_col is not None and j == status_col:
                cells.append(P(v, st('stc', 'Bold', 7.6, 10, status_colour(v))))
            elif j == 0 and first_bold:
                cells.append(P(v, CELLB))
            else:
                cells.append(P(v, font))
        data.append(cells)
        if zebra and k % 2: style.append(('BACKGROUND', (0, i), (-1, i), C(STRIPE)))
        else: style.append(('BACKGROUND', (0, i), (-1, i), C(WHITE)))
        k += 1
    t = Table(data, colWidths=widths, repeatRows=1 if head else 0)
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
    """Twelve steps, customer to month end, in three rows of four, coloured by who acts."""
    STEPS = [
        ('Open the customer', 'Finance officer', 'Customers: Pending', GREEN),
        ('Approve the account', 'Sales mgr + finance mgr', 'Approvals', GREEN),
        ('Place the order', 'Distributor or sales', 'Portal / Orders', GOLD),
        ('Approve the order', 'Sales manager', 'Order approvals', GOLD),
        ('Money cleared', 'Cashier / credit check', 'Deposit or limit', GREEN),
        ('In, empty weight', 'Weighbridge operator', 'Gate, entry bridge', BLUE),
        ('Load the truck', 'Warehouse officer', 'Warehouse → Loading', BLUE),
        ('Loaded weight', 'Weighbridge operator', 'Exit bridge: waybill', BLUE),
        ('Tax invoice', 'Automatic', 'Invoice + cost of sales', MUTED),
        ('Let it out', 'Weighbridge operator', 'Gate: invoice no.', BLUE),
        ('Receipt and WHT', 'Cashier', 'Receipts', GREEN),
        ('Month end', 'Finance', 'Reports, close', GREEN),
    ]

    def __init__(self):
        super().__init__(); self.width = FW; self.bw = 104; self.bh = 52; self.gap = (FW - 4 * self.bw) / 3; self.rowgap = 17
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
        for col, lab in [(GREEN, 'Finance'), (GOLD, 'Sales'), (BLUE, 'Plant: gate, weighbridge, warehouse'), (MUTED, 'Automatic')]:
            c.setFillColor(C(col)); c.roundRect(lx, ly, 18, 6, 2, stroke=0, fill=1)
            c.setFillColor(C(MUTED)); c.setFont('Body', 7.4); c.drawString(lx + 23, ly, lab)
            lx += 30 + c.stringWidth(lab, 'Body', 7.4) + 14


# ---------------------------------------------------------------- page furniture
TOTAL = [0]
DATE = '23 DECEMBER 2026'


def cover(c, doc):
    c.saveState()
    c.setFillColor(C(BG)); c.rect(0, 0, W, H, fill=1, stroke=0)
    c.setFillColor(C(INK)); c.setFont('Bold', 8.2); c.drawString(ML, H - 46, 'GOLDEN CEMENT  /  SMARTPROSYS')
    c.setFillColor(C(MUTED)); c.drawRightString(W - MR, H - 46, f'COMPLETION REPORT  •  {DATE}')
    c.setStrokeColor(C(GOLD)); c.setLineWidth(1); c.line(ML, H - 56, W - MR, H - 56)
    y = H - 150
    c.setFillColor(C(GOLD)); c.setFont('Bold', 8.6); c.drawString(ML, y, 'FINANCE & BILLING   •   SALES MODULE SUGGESTIONS')
    t = Paragraph('Order to cash: the Finance side is built', st('ct', 'Bold', 31, 36, INK))
    _, h = t.wrap(FW - 20, 200); t.drawOn(c, ML, y - 14 - h); y = y - 14 - h
    s = Paragraph('What Finance &amp; Billing built from the Sales Module suggestions for Golden Cement Ghana Limited, '
                  'how each part works, who signs what, and how it was tested.', st('cs', size=12.5, lead=17.5, color=MUTED))
    _, h = s.wrap(FW - 40, 200); s.drawOn(c, ML, y - 12 - h); y = y - 12 - h - 30
    tiles = [('18', 'changes built, in four phases'), ('8', 'new finance reports'),
             ('2', 'sign-offs on every credit note: sales, then finance'), ('360', 'automated tests passing')]
    tw = (FW - 3 * 10) / 4
    for i, (n, lab) in enumerate(tiles):
        x = ML + i * (tw + 10)
        c.setFillColor(C(WHITE)); c.setStrokeColor(C(LINE)); c.setLineWidth(.7); c.roundRect(x, y - 78, tw, 78, 8, stroke=1, fill=1)
        c.setFillColor(C(GOLD)); c.setFont('Bold', 26); c.drawString(x + 12, y - 38, n)
        p = Paragraph(lab, st('tl', size=8.4, lead=10.8, color=MUTED)); _, ph = p.wrap(tw - 22, 40); p.drawOn(c, x + 12, y - 48 - ph)
    y -= 100
    box_h = 86
    c.setFillColor(C(MINT)); c.roundRect(ML, y - box_h, FW, box_h, 6, stroke=0, fill=1)
    c.setFillColor(C(GREEN)); c.rect(ML, y - box_h, 3.5, box_h, stroke=0, fill=1)
    c.setFont('Bold', 7.8); c.drawString(ML + 16, y - 18, f'STATUS ON {DATE}')
    p = Paragraph('All four phases are built and tested on the development system. They are not on the team test site yet: they go there '
                  'with the next release, once it is approved. Two items wait on others: live GRA E-VAT signing, and weights taken only '
                  'from the scales.', st('cb', size=9.6, lead=13.4))
    _, ph = p.wrap(FW - 32, 70); p.drawOn(c, ML + 16, y - 25 - ph)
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
    c.drawString(ML, 44, 'Prepared by Finance & Billing for the Golden Cement project team: finance, sales, operations and management.')
    c.setStrokeColor(C(LINE)); c.line(ML, 58, W - MR, 58)
    c.restoreState()


def later(c, doc):
    c.saveState()
    c.setFillColor(C(BG)); c.rect(0, 0, W, H, fill=1, stroke=0)
    c.setFillColor(C(INK)); c.setFont('Bold', 7.6); c.drawString(ML, H - 42, 'GOLDEN CEMENT  /  SMARTPROSYS')
    c.setFillColor(C(MUTED)); c.drawRightString(W - MR, H - 42, f'FINANCE COMPLETION REPORT  •  {DATE}')
    c.setStrokeColor(C(GOLD)); c.setLineWidth(.9); c.line(ML, H - 51, W - MR, H - 51)
    c.setStrokeColor(C(LINE)); c.setLineWidth(.6); c.line(ML, 44, W - MR, 44)
    c.setFillColor(C(MUTED)); c.setFont('Bold', 7.1); c.drawString(ML, 31, 'SALES SUGGESTIONS  |  FINANCE & BILLING COMPLETION REPORT')
    c.setFillColor(C(GOLD)); c.setFont('Bold', 8.2)
    c.drawRightString(W - MR, 30, f'{doc.page:02d} / {TOTAL[0]:02d}' if TOTAL[0] else f'{doc.page:02d}')
    c.restoreState()


CONTENTS = [('summary', 'Summary'), ('flow', 'The flow, order to bank'), ('coverage', 'Coverage, item by item'),
            ('customers', 'Customers and withholding tax'), ('commercial', 'Prices, credit notes, returns, rebates'),
            ('costing', 'Cost of sales and profit'), ('entries', 'Automatic accounting entries'), ('duties', 'Who signs what'),
            ('reports', 'Reports'), ('differences', 'Where the system differs, and why'), ('waiting', 'Waiting on others'),
            ('testing', 'Testing, status and go-live'), ('glossary', 'Terms used')]

B1, B2, B3, B4 = 'Built · Phase 1', 'Built · Phase 2', 'Built · Phase 3', 'Built · Phase 4'
IP, WT, DF = 'In place', 'Waiting', 'Differs'


def story():
    s = [Spacer(1, 1), NextPageTemplate('body'), PageBreak()]

    # 01 summary
    s += section(1, 'summary', 'Summary', 'Everything on the Finance side is in place',
                 'The Sales Module document sets one rule above the rest: no cement leaves the plant without an approved order, cleared money, '
                 'a locked weighing and a sequential tax invoice. This report covers every part of the document that belongs to Finance &amp; Billing. '
                 'Much of it was already in the system; the 18 changes that were missing were built in four phases on 22 and 23 December 2026.')
    s += bullets([
        '<b>No truck leaves without its tax invoice.</b> Every cement truck, credit customers included, is invoiced the moment it is dispatched, '
        'from the actual bags or net weight. If the invoice can’t be issued, the gate keeps the truck inside until finance issues it.',
        '<b>Customers are set up for tax correctly.</b> There are nine categories, and only construction firms, real-estate developers, factories, NGOs and '
        'government agencies can withhold tax. New customers wait for the sales manager and the finance manager before they can order.',
        '<b>Golden Cement’s own exemption works by itself.</b> While its GRA certificate is valid, no customer can deduct withholding tax and invoices '
        'say so. The finance manager is warned 30 days before it expires.',
        '<b>Prices and corrections need two signatures.</b> Special prices, every credit note, returns and volume rebates are reviewed by the sales '
        'manager and approved by the finance manager.',
        '<b>Cost and profit are real.</b> Cost of sales uses the weighted average cost of the cement in the store. Profit per bag and per tonne is shown '
        'to finance and management only.',
        '<b>The books are protected.</b> Manual journals can’t touch trade receivables or finished cement, and no weighing can be dated into a closed month.',
        '<b>Eight new reports</b> cover dispatch against invoices, withholding tax, the output VAT register, the sales register, profit and cost variance.'])
    s.append(Spacer(1, 8))
    s.append(callout('Two items wait on others',
                     'Live signing of invoices with GRA E-VAT needs Golden Cement’s GRA credentials, and taking weights only from the scales needs the '
                     'scale PCs connected. Both are ready on the system side (section 11).', GOLD, PALE))
    s.append(Spacer(1, 8))
    s.append(KeepTogether([P('The four phases', H2), table(['PHASE', 'WHAT IT BUILT', 'ITEMS'], [
        ['1 · Dispatch controls', 'Every truck invoiced before it leaves; dispatch and invoicing reconciliation; receivables and finished cement '
                                  'closed to manual journals; no weighing dated into a closed month; statements e-mailed daily, weekly or monthly.', '1–4'],
        ['2 · Customers and tax', 'Nine customer categories with locked withholding; approval of new customers; tax class, trade name and GPS address; '
                                  'Golden Cement’s withholding exemption; withholding reports.', '5–9'],
        ['3 · Commercial controls', 'Special prices; every credit note signed by sales and finance; returns back into stock; volume rebates.', '10–13'],
        ['4 · Costing and reports', 'Weighted average cost; profit per bag and per tonne; output VAT register; sales register; credit limit use and '
                                    'margin by customer.', '14–18'],
    ], [112, FW - 158, 46], first_bold=True)]))

    # 02 flow
    s += [PageBreak()] + section(2, 'flow', 'How it runs', 'The flow, order to bank',
                                 'A cement sale takes twelve steps from opening the customer to the month-end close. Each step unlocks the next; '
                                 'nobody types again what an earlier step recorded.')
    s.append(FlowDiagram())
    s.append(Spacer(1, 12))
    s.append(table(['#', 'WHO', 'WHERE', 'WHAT HAPPENS'], [
        ['1', 'Finance officer', 'Finance → Customers', 'Opens the customer with TIN, category, tax class, trade name and GPS address. It starts as Pending.'],
        ['2', 'Sales manager, then finance manager', 'Approvals', 'The sales manager reviews; the finance manager approves the withholding flag, limit and tax class.'],
        ['3', 'Distributor or sales', 'Portal, or Sales → Orders', 'Places the order. Prices come from the customer’s price list; nobody types a price.'],
        ['4', 'Sales manager', 'Sales → Order approvals', 'Approves the order. A price below the list needs a special price, approved by the finance manager.'],
        ['5', 'Cashier, credit check', 'Payments; automatic', 'Prepaid: payment confirmed and held as a deposit. Credit: everything owed and ordered must fit the limit.'],
        ['6', 'Weighbridge operator', 'Gate, then entry bridge', 'Lets the truck in on its loading slip and takes its empty weight.'],
        ['7', 'Warehouse officer', 'Warehouse → Loading', 'Loads the truck and marks it loaded.'],
        ['8', 'Weighbridge operator', 'Exit bridge', 'Takes the loaded weight. The net weight goes on the waybill.'],
        ['9', 'Automatic', 'Billing', 'Tax invoice from the waybill quantity and order price, with cost of sales; a deposit is applied at once.'],
        ['10', 'Weighbridge operator', 'Gate', 'Lets the truck out only with its invoice number; if it failed, finance issues it from Unbilled deliveries.'],
        ['11', 'Cashier', 'Finance → Receipts', 'Records payment. Withholding needs the certificate number, and is refused while Golden Cement is exempt.'],
        ['12', 'Finance', 'Reports; Month close', 'Ageing, statements, reconciliations, the VAT and withholding returns, and the close.'],
    ], [22, 100, 108, FW - 230], font=st('cf', size=7.9, lead=10.4), pad=3.2))
    s.append(Spacer(1, 5))
    s.append(P('Until the scale PCs are connected, steps 8 to 10 happen together at the gate: it takes the dispatch and issues the invoice as it lets the '
               'truck out. Either way the invoice exists before the truck leaves.', SMALL))

    # 03 coverage
    s += section(3, 'coverage', 'Coverage, item by item', 'What the document asks, and what the system does',
                 'Each row is a requirement from the document. <font color="#27745E"><b>Built</b></font> means it was added in one of the four phases; '
                 '<font color="#3C647D"><b>In place</b></font> means it was already in the system; <font color="#A47730"><b>Waiting</b></font> means it '
                 'depends on others; <font color="#A15C3C"><b>Differs</b></font> is explained in section 10.')
    COVER = [
        ('GROUP', '1 · Core controls'),
        ['No cement leaves without an approved order, cleared credit or prepayment, a locked weighing and a sequential tax invoice',
         'Orders are approved, money is checked before a loading slip is issued, weighings are tied to the slip, and the gate refuses to let a truck out '
         'without its invoice number.', 'Order approvals; Gate', B1],
        ['The invoice is never made from the order alone; it is made after loading and the outbound weighing, from the actual net weight or bags',
         'Every cement truck is invoiced at dispatch from its loading slip, credit customers too. Before Phase 1, credit customers waited for a billing run.',
         'Automatic', B1],
        ['Flag each customer’s right to withhold tax at onboarding', 'Nine customer categories; the withholding switch exists only for the five that may withhold.',
         'Customers', B2],
        ['Zero withholding while Golden Cement holds a GRA exemption', 'Automatic on invoices and receipts for as long as the certificate is valid.',
         'Prices and tax', B2],
        ('GROUP', '3.1 · Customer onboarding'),
        ['Mandatory fields: legal and trade name, address, GPS / region, contacts, TIN, category, price tier, tax classification',
         'Trade name, GhanaPost GPS address, category and tax class added. The TIN is required and can’t be used twice. Each customer has a price list.',
         'Customers', B2],
        ['“Eligible to deduct WHT” tied to the category; locked to No for distributors, wholesalers, retailers and individuals',
         'The switch is only open for construction firms, real-estate developers, factories, NGOs and government agencies; the database refuses anything else. '
         'Existing customers were moved into the new categories.', 'Customers', B2],
        ['The finance manager approves the WHT flag, credit limit and tax flags before the account is active',
         'New customers start as Pending: the sales manager reviews, the finance manager approves. After approval, only the finance manager can change '
         'the withholding flag or the tax class.', 'Approvals', B2],
        ('GROUP', '3.2 · Golden Cement’s withholding exemption'),
        ['Certificate number, start date, expiry date, upload', 'Recorded by the finance manager with its dates and the scanned certificate.', 'Prices and tax', B2],
        ['Force 0% on every invoice and receipt; print the exemption note', 'Receipts refuse a withholding deduction; invoices print the exemption reference.',
         'Receipts; invoices', B2],
        ['Alert the finance manager 30 days before expiry; normal rules the day after', 'E-mail 30 days before; normal rules return the day after expiry.',
         'Automatic', B2],
        ('GROUP', '3.3 · Sales orders and prices'),
        ['Standard product codes linked to stock and revenue accounts', 'Separate products for bulk and each bagged grade, with bagged and bulk revenue accounts.',
         'Products', IP],
        ['Prices pulled from the approved price list', 'Prices come from the customer’s price list. Every price list change needs the finance manager.',
         'Prices and tax', IP],
        ['Price overrides need the commercial manager and the finance manager', 'Special price: a sales officer asks, the sales manager reviews, the finance manager approves.',
         'The order', B3],
        ('GROUP', '3.4 · Money cleared before loading'),
        ['Prepaid: cleared deposit at least the order value; unconfirmed bank slips don’t release loading',
         'Payment is confirmed by finance before the slip is issued, held as a customer deposit and applied to the invoice when it’s issued.', 'Payments', IP],
        ['Credit: balance + open uninvoiced orders + new order within the limit; nothing overdue past the grace period',
         'Balance, unbilled deliveries, open orders and the new order must fit the limit. Accounts overdue more than 45 days are held.', 'Credit control', IP],
        ('GROUP', '3.5 · Gate, loading, weighbridge and waybill'),
        ['Empty weight captured from the scale; manual typing disabled', 'The weighbridge connection is built; until the scale PCs connect, weights are entered by hand.',
         'Weighbridge', WT],
        ['Net = gross − tare; the waybill takes the cement out of stock and posts cost of sales', 'Net worked out at the exit bridge; cost of sales posted with the invoice '
         'issued at the same dispatch.', 'Automatic', IP],
        ['No waybill backdated into a closed period', 'No weighing, and so no waybill or invoice built on it, can be dated into a closed month.', 'Weighbridge', B1],
        ('GROUP', '3.6 · Invoicing and GRA compliance'),
        ['Invoice made right after the waybill and before the gate exit', 'Issued at dispatch; a truck whose invoice failed waits until finance issues it from '
         'Unbilled deliveries.', 'Automatic; Gate', B1],
        ['Quantity from the waybill, price from the order; billing staff can’t edit either', 'Both come across automatically and can’t be changed on the invoice.',
         'Billing', IP],
        ['VAT, NHIL, GETFund; sequential numbers never reused; posted invoices never deleted; QR code',
         'All in place. Corrections go through credit or debit notes.', 'Billing', IP],
        ['Submit each invoice for E-VAT fiscalisation', 'Signing and the QR code are built and run in test mode until Golden Cement’s GRA credentials arrive.',
         'Billing', WT],
        ('GROUP', '4 · Accounting control'),
        ['The five posting scenarios', 'Posted automatically, as section 7 shows.', 'Automatic', IP],
        ['Customer balances always equal the receivables control account', 'Trade receivables moves only through invoices, receipts, credit notes and write-offs, '
         'each tagged with its customer. The sales register is tested against the ledger.', 'Ledger', IP],
        ['Manual journals to receivables control or finished cement blocked', 'Refused outright.', 'Accounting → Journals', B1],
        ('GROUP', 'Notes · Costing and profit'),
        ['Weighted average costing, with the budgeted cost per bag kept for variance', 'Cost of sales uses the weighted average; the monthly standard cost is kept, '
         'and a report compares the two.', 'Costing; Reports', B4],
        ['Profit per bag and per tonne, hidden from sales reps, dispatchers and weighbridge clerks',
         'By product and customer, for finance, the sales manager, the general manager and the executive only.', 'Profitability', B4],
        ['Bulk and bagged cement as separate products', 'Already separate, so bag and packing costs never mix with bulk.', 'Products', IP],
        ['Haulage and rebates kept apart from ex-works profit', 'Haulage has its own revenue account and is left out of profit per bag; rebates post to their own account '
         'and are shown apart.', 'Ledger; Profitability', B3],
        ['Cost of sales holds direct production costs only', 'Production reports carry materials, packaging, energy and labour; they can also carry factory overhead.',
         'Costing', DF],
    ]
    groups, cur = [], []
    for r in COVER:
        if isinstance(r, tuple) and cur:
            groups.append(cur); cur = []
        cur.append(r)
    groups.append(cur)
    for gi, g in enumerate(groups):
        s.append(KeepTogether([table(['THE DOCUMENT ASKS', 'WHAT THE SYSTEM DOES', 'WHERE', ''] if gi == 0 else None, g,
                                     [128, 228, 86, FW - 442], status_col=3, font=st('cv', size=8, lead=10.7), pad=4, cols=4)]))

    # 04 customers
    s += section(4, 'customers', 'Phase 2', 'Customers and withholding tax',
                 'Who a customer is now decides whether they may withhold tax from Golden Cement, and every new account is checked by sales and finance first.')
    s.append(KeepTogether([P('Customer categories', H2), table(['CATEGORY', 'MAY WITHHOLD TAX', 'NOTE'], [
        ['Distributor', 'No: locked', 'Pays the full invoice.'],
        ['Wholesaler', 'No: locked', ''],
        ['Retailer', 'No: locked', ''],
        ['Individual / cash buyer', 'No: locked', 'Walk-in buyers.'],
        ['Construction firm', 'Yes, if ticked', 'Deducts at receipt, with the certificate number.'],
        ['Real-estate developer', 'Yes, if ticked', ''],
        ['Factory', 'Yes, if ticked', ''],
        ['NGO', 'Yes, if ticked', ''],
        ['Government agency', 'Yes, if ticked', ''],
    ], [130, 104, FW - 234], first_bold=True)]))
    s.append(Spacer(1, 4))
    s.append(P('Existing customers were moved across: contractors became construction firms, institutions became government agencies, walk-in buyers '
               'became individuals, retailers stayed retailers and the rest became distributors. Where a customer had withholding switched on in a '
               'category that can’t withhold, it was switched off.', SMALL))
    s.append(P('New customers', H2))
    s += bullets([
        '<b>Opened in Finance</b> by a finance officer: it starts as Pending, the sales manager reviews it and the finance manager approves it.',
        '<b>From a distributor’s application</b> on the portal that the sales manager has already approved: the finance manager approves the account.',
        '<b>While pending</b> the customer can’t order or be invoiced. A rejected customer can be corrected and sent again.',
        '<b>After approval</b>, only the finance manager can change the withholding flag or the tax class. Credit limit raises need a reason and approval.',
        '<b>Tax class</b> sets the tax on that customer’s quotes, orders and invoices: Standard (VAT, NHIL and GETFund), Exempt (no VAT) or Zero-rated (exports).',
        '<b>Trade name and GhanaPost GPS address</b> are kept on the customer and printed on invoices.'])
    s.append(KeepTogether([P('Golden Cement’s own withholding exemption', H2),
                           P('Kept under Finance → Prices and tax. Only the finance manager can record or withdraw it.'),
                           table(['THE DOCUMENT ASKS', 'IN THE SYSTEM', ''], [
        ['“GCGL WHT Exempt Active” switch', 'The certificate itself is the switch: the exemption applies on any day a recorded certificate covers, unless '
                                           'the finance manager has withdrawn it with a reason. There is no separate switch to forget.', 'Built'],
        ['Certificate number, start and expiry dates', 'All required.', 'Built'],
        ['Certificate upload', 'The scanned certificate is stored with it.', 'Built'],
        ['0% on every invoice', 'Invoices carry no withholding and print the exemption reference.', 'Built'],
        ['0% on every receipt', 'A receipt that tries to deduct withholding is refused while the exemption is valid.', 'Built'],
        ['Alert 30 days before expiry', 'The finance manager is e-mailed once, 30 days before.', 'Built'],
        ['Back to normal the day after expiry', 'Automatic, unless a new certificate has been recorded.', 'Built'],
        ['Report of deductions and zeroed invoices', '<b>Withholding tax deducted by customers</b>, by category, and <b>Invoices under the withholding exemption</b>.', 'Built'],
    ], [138, FW - 184, 46], status_col=2, first_bold=True)]))

    # 05 commercial
    s += section(5, 'commercial', 'Phase 3', 'Prices, credit notes, returns and rebates',
                 'Anything that lowers what a customer pays now needs the sales manager’s review and the finance manager’s approval.')
    s.append(KeepTogether([P('Special prices', H2)] + bullets([
        '<b>Where:</b> on an open order, under Products: <i>Ask for a special price</i>, with the new price per product and the reason.',
        '<b>Who:</b> a sales officer asks, the sales manager reviews, the finance manager approves. A request from the sales manager goes straight to the finance manager.',
        '<b>Rules:</b> the price must be below the list price. Once approved it holds when the order’s date changes or the order is approved, and it drops '
        'if the products or quantities change.'])))
    s.append(KeepTogether([P('Credit notes', H2)] + bullets([
        '<b>Every credit note, at any amount,</b> is reviewed by the sales manager and approved by the finance manager. Before Phase 3 a supervisor approved '
        'those up to GHS 5,000.',
        '<b>Kinds:</b> part of the invoice, the whole invoice, cement returned undamaged, and volume rebates.',
        '<b>Credit larger than what’s still owed</b> on a part-paid invoice: the rest goes to the distributor’s account as credit for later orders.'])))
    s.append(KeepTogether([P('Returns back into stock', H2)] + bullets([
        '<b>Credit:</b> on the invoice, choose <i>Cement returned to the store, undamaged</i>, the product and how much came back. It’s credited at the invoice’s price.',
        '<b>Stock:</b> once approved, the warehouse receives the cement in Warehouse → Returns. It comes back at the cost the invoice took '
        '(Dr finished cement, Cr cost of sales).',
        '<b>Damaged cement:</b> a part credit only, with no stock movement, as the document asks.'])))
    s.append(KeepTogether([P('Volume rebates', H2)] + bullets([
        '<b>Agreement:</b> per distributor, monthly or quarterly, with one to six tonnage tiers. The finance manager or the sales manager sets them up.',
        '<b>How it’s worked out:</b> the highest tier reached sets a rate per tonne on every tonne invoiced in the period, less cement returned.',
        '<b>When:</b> automatically on the 1st of each month at 06:30 for the month before (quarterly agreements at quarter end), or by hand with <i>Work out</i>.',
        '<b>Paid:</b> finance raises each rebate as a credit note to the distributor’s account; the sales manager reviews and the finance manager approves. '
        'It posts to 4910 Volume rebates, so it never lowers profit per bag.',
        '<b>Where:</b> Finance → Volume rebates and Sales → Volume rebates.'])))
    s.append(KeepTogether([P('Example (illustrative): a monthly agreement with two tiers', SMALL), table(['TIER', 'TONNES IN THE MONTH', 'REBATE PER TONNE'], [
        ['1', '500 t or more', 'GHS 5'], ['2', '1,000 t or more', 'GHS 8'],
    ], [60, 200, FW - 260]), Spacer(1, 3),
        P('A distributor invoiced for 1,240 t with 40 t returned has 1,200 t. That reaches tier 2, so the rebate is 1,200 × GHS 8 = GHS 9,600 before tax.', SMALL)]))

    # 06 costing
    s += section(6, 'costing', 'Phase 4', 'Cost of sales and profit',
                 'Cost of sales is now the weighted average cost of the cement in the store, as the document asks. The monthly standard cost is kept alongside '
                 'it for the variance report.')
    s += bullets([
        '<b>Into the store:</b> each month’s production report records the tonnes made and their cost: materials, packaging, energy and labour.',
        '<b>Average cost a tonne</b> = value in the store ÷ tonnes in the store, counting production at cost, less what was sold, plus what came back.',
        '<b>Each truck:</b> its cost of sales is its tonnes × that product’s average at the moment it’s invoiced. Every costed line is kept, with the product, '
        'tonnes, cost a tonne and how it was worked out.',
        '<b>Fallback:</b> where no production is recorded for a product, or the store shows none left, the month’s standard cost is used and the line is marked Standard.',
        '<b>Past sales</b> (before 23 December 2026) are kept at the standard cost they were posted at. Nothing was re-posted.',
        '<b>Returns</b> come back into the store at the cost their invoice took.'])
    s.append(KeepTogether([P('Worked example', H2), table(['STEP', 'WHAT HAPPENED', 'COST A TONNE'], [
        ['Last month', 'Production report: 100 t, materials GHS 60,000 + energy GHS 20,000 = GHS 80,000.', 'GHS 800.00'],
        ['Truck 1', '300 bags of 50 kg (15 t). Cost of sales 15 × 800 = GHS 12,000. The store now holds 85 t worth GHS 68,000.', 'GHS 800.00'],
        ['This month', 'Production report: 50 t costing GHS 55,000, so this month’s standard cost is GHS 1,100 a tonne. The store now holds 135 t worth GHS 123,000.',
         'GHS 911.11'],
        ['Truck 2', '300 bags (15 t). Cost of sales 15 × 911.11 = GHS 13,666.67, not 15 × 1,100 = GHS 16,500.', 'GHS 911.11'],
        ['Variance', 'Actual GHS 25,666.67 against standard GHS 28,500.00: GHS 2,833.33 below standard, GHS 42.78 a bag.', ''],
        ['Profit', '600 bags sold at GHS 100 = GHS 60,000. Gross profit GHS 34,333.33 (57.2%): GHS 1,144.44 a tonne, GHS 57.22 a bag.', ''],
    ], [70, FW - 160, 90], first_bold=True), Spacer(1, 3),
        P('Figures from the automated test that proves the method. No truck has been dispatched on the development system since the change.', SMALL)]))
    s.append(KeepTogether([P('Profitability: who sees it and what it shows', H2), table(['', 'DETAIL'], [
        ['Who sees it', 'Finance officers, finance supervisors, the finance manager, the executive, the sales manager and the general manager.'],
        ['Who doesn’t', 'Sales officers, cashiers, the weighbridge and the warehouse. The page is hidden, typing its address sends them back, the data is refused '
                        'and the profit reports don’t appear in their report list.'],
        ['Where', 'Finance → Profitability, Sales → Profitability and General manager → Profitability, for any dates.'],
        ['By product and by customer', 'Tonnes, bags, sales after credit notes, cost of sales, gross profit, margin %, profit a tonne and profit a bag.'],
        ['Also shown', 'Cement in the store at cost (tonnes, value, average and standard cost a tonne); rebates in the period, shown apart; any invoice '
                       'without a cost, flagged.'],
        ['Left out', 'Haulage (its own revenue account) and volume rebates, so the figure is ex-works profit.'],
    ], [112, FW - 112], first_bold=True)]))

    # 07 entries
    sec7 = section(7, 'entries', 'Automatic accounting entries', 'Automatic accounting entries',
                 'The document’s five scenarios, as the system posts them. The figures use the document’s basis: net price GHS 100,000, tax GHS 20,000 '
                 '(VAT 15%, NHIL 2.5%, GETFund 2.5%), invoice GHS 120,000, cost of sales GHS 80,000. Nobody types any of these journals.')
    s += sec7[:2]
    s.append(KeepTogether(sec7[2:] + [P('Every sale: at dispatch, before the truck leaves', H2), entries([
        ('1100 Trade receivables (the customer)', '120,000.00', ''), ('4000 Cement sales: bagged (4010 for bulk)', '', '100,000.00'),
        ('2200 VAT output', '', '15,000.00'), ('2201 NHIL output', '', '2,500.00'), ('2202 GETFund levy output', '', '2,500.00'),
        ('5000 Cost of sales (weighted average)', '80,000.00', ''), ('1220 Inventory: finished cement', '', '80,000.00'),
        ('<b>Total</b>', '<b>200,000.00</b>', '<b>200,000.00</b>')])]))
    s.append(Spacer(1, 4))
    s.append(table(['SCENARIO', 'THEN', 'DEBIT', 'CREDIT'], [
        ['1 · Credit sale, distributor or retailer', 'Customer pays in full', 'Bank 120,000', '1100 Trade receivables 120,000'],
        ['2 · Prepaid sale', 'Deposit clears before loading', 'Bank 120,000', '2100 Customer deposits 120,000'],
        ['', 'At dispatch, after the sale entry above', '2100 Customer deposits 120,000', '1100 Trade receivables 120,000'],
        ['3 · Withholding customer, no exemption', 'Customer pays net of 3%, certificate number required', 'Bank 117,000; 1110 Withholding tax credits 3,000',
         '1100 Trade receivables 120,000'],
        ['4 · Withholding customer, Golden Cement exempt', 'Customer pays in full; a deduction is refused', 'Bank 120,000', '1100 Trade receivables 120,000'],
        ['5 · Return, 10% of the invoice', 'Credit note approved', '4900 Sales returns 10,000; 2200 VAT 1,500; 2201 NHIL 250; 2202 GETFund 250',
         '1100 Trade receivables 12,000 (2100 Customer deposits for any part above what’s owed)'],
        ['', 'Undamaged cement received back', '1220 Inventory: finished cement 8,000', '5000 Cost of sales 8,000'],
        ['Volume rebate', 'Credit note approved', '4910 Volume rebates (net); output tax', '2100 Customer deposits (the distributor’s account)'],
    ], [112, 118, 140, FW - 370], font=st('ce', size=7.9, lead=10.5), pad=3.6))
    s.append(Spacer(1, 5))
    s.append(P('The document posts cost of sales when the waybill is posted and lets the invoice clear a deposit directly. The system posts cost of sales with '
               'the invoice, which is issued at the same dispatch, and applies the deposit to the invoice in the same moment. The balances are the same '
               '(section 10).', SMALL))

    # 08 duties
    s += section(8, 'duties', 'Segregation of duties', 'Who signs what',
                 'The document’s approval table, row by row, against the system. The document’s job titles map onto the system’s roles as shown below.')
    s.append(table(['ACTION', 'THE DOCUMENT', 'THE SYSTEM', ''], [
        ['Open a customer', 'Sales officer → commercial manager → finance manager', 'Finance officer opens it (or the distributor applies) → sales manager → finance manager', 'Matches'],
        ['Set “eligible to deduct WHT”', 'Sales / AR officer → commercial manager → finance manager', 'Set on the customer, approved with it by the sales manager and finance '
                                                                                                       'manager; after that, finance manager only', 'Matches'],
        ['Golden Cement’s exemption', 'Finance → finance manager (upload)', 'Finance manager only', 'Matches'],
        ['Set or raise a credit limit', 'AR officer → credit controller → finance manager / GM', 'Asked with a reason → finance supervisor up to GHS 500,000, finance '
                                                                                               'manager above; one signature', 'Differs'],
        ['Standard sales order', 'Sales officer → price list check → automatic within the limit', 'Placed at list prices → the sales manager approves every order', 'Differs'],
        ['Price override, special discount', 'Sales officer → commercial manager → finance manager', 'Sales officer → sales manager → finance manager', 'Matches'],
        ['Release a credit or overdue hold', 'AR officer → finance manager / GM, with a reason', 'Asked with a reason → credit controller up to GHS 100,000, finance '
                                                                                               'manager above', 'Differs'],
        ['Empty and loaded weights, waybill', 'Weighbridge officer → dispatch supervisor → locked to the scale', 'Weighbridge operator; from the scale once the PCs '
                                                                                                                'connect', 'Waiting'],
        ['Post the tax invoice', 'System, from waybill and order → exceptions only', 'Automatic at dispatch; failures handled in Unbilled deliveries', 'Matches'],
        ['Credit note, volume rebate', 'AR officer → commercial manager → finance manager', 'Finance officer → sales manager → finance manager', 'Matches'],
        ['Record a receipt with WHT', 'Treasury / AR → bank feed, certificate check → finance manager', 'Cashier; certificate number required; statements imported '
                                                                                                         'and matched in Banking', 'Differs'],
    ], [96, 140, 186, FW - 422], status_col=3, font=st('cd', size=7.9, lead=10.5), pad=3.8))
    s.append(KeepTogether([P('Job titles in the document, and the role that does it', H2), table(['THE DOCUMENT', 'IN THE SYSTEM'], [
        ['Commercial manager', 'Sales manager'], ['AR officer, billing officer', 'Finance officer'], ['Treasury', 'Cashier'],
        ['Credit controller', 'Credit controller'], ['Dispatch supervisor', 'Weighbridge supervisor'], ['Plant manager', 'General manager'],
        ['Executive management', 'Executive'], ['Finance manager', 'Finance manager'],
    ], [FW / 2, FW / 2], first_bold=True)]))

    # 09 reports
    s += section(9, 'reports', 'Reports', 'Reports',
                 'All reports are under Finance → Reports, with print, Excel and CSV export. Profit reports appear only for the roles allowed to see profit.')
    s.append(table(['THE DOCUMENT’S REPORT', 'IN THE SYSTEM', ''], [
        ['Daily dispatch and invoicing reconciliation', '<b>Dispatch and invoicing reconciliation</b>: one row per truck that left, with gate pass, weighing, invoice and a check.',
         'New · Phase 1'],
        ['AR ageing, summary and detailed, with credit limit use', '<b>Aged receivables</b>: current, 1–30, 31–60, 61–90 and over 90 days, now with each customer’s credit '
                                                                'limit and the % used.', 'Updated · Phase 4'],
        ['Customer statement of account', 'Customer statement on screen and as a PDF: invoices, credit notes, receipts, withholding and running balance. Now also e-mailed '
                                          'daily, weekly or monthly, as set on the customer.', 'Updated · Phase 1'],
        ['WHT receivable and exemption report', '<b>Withholding tax deducted by customers</b>, by category, and <b>Invoices under the withholding exemption</b>.', 'New · Phase 2'],
        ['Sales and gross margin by product and customer', '<b>Profit by product</b> and <b>Gross margin by customer</b>: tonnes, bags, net revenue, cost of sales, margin '
                                                          'in GHS and %, and price a tonne. Also the Profitability page.', 'New · Phase 4'],
        ['Output VAT and statutory levy register', '<b>Output VAT and levies register</b>: every invoice, debit note and credit note with TIN, net, VAT, NHIL, GETFund, '
                                                   'total and E-VAT status.', 'New · Phase 4'],
        ['Sales register', '<b>Sales register</b>: per customer, opening balance, sales, credit notes, payments, write-offs, adjustments and closing balance, for '
                           'any month or year.', 'New · Phase 4'],
        ['Not in the document', '<b>Cost of sales against standard cost</b>: actual against standard by month and product, a tonne and a bag.', 'New · Phase 4'],
    ], [134, FW - 216, 82], status_col=2, first_bold=True))
    s.append(Spacer(1, 5))
    s.append(P('Reports that were already there and still apply: the VAT, NHIL and GETFund return, revenue by product and by customer, tonnage reconciliation, '
               'unbilled deliveries, withholding certificates, credit notes and write-offs, customer balances and collections.', SMALL))

    # 10 differences
    s += section(10, 'differences', 'Deliberate choices', 'Where the system differs from the document, and why',
                 'These are the only places where the system does something other than what the document says. Four are open for management to decide.')
    s.append(table(['THE DOCUMENT SAYS', 'THE SYSTEM DOES', 'WHY, OR WHAT TO DECIDE'], [
        ['Post cost of sales when the waybill is posted', 'Posts it with the invoice, which is issued at the same dispatch.',
         'The same moment, in one record: the invoice and its cost can’t drift apart.'],
        ['The invoice clears a prepaid deposit directly', 'Posts the invoice to trade receivables and applies the deposit to it automatically in the same moment.',
         'Same balances; the customer’s statement shows the invoice and the deposit applied.'],
        ['Customer master started by a sales officer', 'Started by a finance officer, or by the distributor’s own application.',
         'Finance checks the TIN and tax details at the start; the sales manager still reviews.'],
        ['Daily, weekly and monthly billing', 'Every truck is invoiced at dispatch; the setting now says how often statements are e-mailed.',
         'Needed so no truck leaves unbilled. Agreed on 22 December 2026.'],
        ['Receipts checked by an automatic bank feed', 'Statements are imported and matched in Finance → Banking.', 'There is no live bank connection.'],
        ['Standard orders approved automatically within the limit', 'The sales manager approves every order.',
         '<b>Open:</b> this is the agreed order flow at Golden Cement; it can be relaxed if management wants.'],
        ['Credit limits: credit controller reviews, finance manager or GM approves', 'Finance supervisor up to GHS 500,000, finance manager above, one signature.',
         '<b>Open:</b> can be changed to credit controller, then finance manager.'],
        ['Credit and overdue holds released by the finance manager or GM only', 'Credit controller up to GHS 100,000, finance manager above, with a reason.',
         '<b>Open:</b> can be changed to the finance manager only.'],
        ['Cost of sales holds no overhead', 'A production report can include factory overhead as a cost type. Admin salaries, marketing and office rent are never '
                                            'production costs.', '<b>Open:</b> leave overhead off production reports, or remove the option.'],
    ], [132, 176, FW - 308], first_bold=True))
    s.append(Spacer(1, 6))
    s.append(callout('Open decisions', 'Order approval, credit limit signatures, hold releases and overhead in cost of sales. Each is a small change once management '
                                       'decides; until then the system works as described above.', RED, BLUSH))

    # 11 waiting
    sec = section(11, 'waiting', 'Outside Finance', 'Waiting on others',
                  'Two items in the document need something from outside the system. The system side of both is built.')
    s.append(KeepTogether(sec[1:] + [table(['ITEM', 'READY NOW', 'NEEDS', 'THEN'], [
        ['Live GRA E-VAT signing', 'Invoice signing and the QR code, running in test mode. The setting “Sign invoices through GRA E-VAT” is off.',
         'Golden Cement’s GRA E-VAT credentials and specification, from GRA onboarding.', 'Enter the credentials, test against GRA, switch the setting on.'],
        ['Weights only from the scales', 'The weighbridge connection and its documentation for the weighbridge team. Weights are typed in Manual entry today.',
         'The two scale PCs connected.', 'Allow manual entry only to a supervisor when a scale is down; let the exit bridge issue the invoice.'],
    ], [92, 150, 120, FW - 362], first_bold=True)]))

    # 12 testing
    s += section(12, 'testing', 'Testing and status', 'Testing, status and go-live')
    s += bullets([
        '<b>Automated tests:</b> all 360 API tests pass after Phase 4, including 17 new ones: 4 for dispatch and journals (Phase 1), 5 for customers and tax '
        '(Phase 2), 5 for special prices, credit notes, returns and rebates (Phase 3) and 3 for costing and reports (Phase 4).',
        '<b>What they prove, for example:</b> a credit customer’s truck is invoiced as it is weighed out, and one whose invoice fails waits at the gate; only the '
        'five categories may withhold; customers don’t withhold while Golden Cement is exempt; a return comes back at its invoice’s cost; a rebate is worked out '
        'at month end; the weighted average example in section 6; only the six allowed roles see profit; the sales register ties to the ledger.',
        '<b>Web:</b> the type check is clean and all 193 web unit tests pass. In the browser on the development system: the rebates, returns and special price '
        'screens; the Profitability page for the finance manager, the sales manager and the general manager; the sales officer turned away; and the three new '
        'reports, all without page errors.',
        '<b>Database updates:</b> V96 (customer categories, approvals, the exemption), V97 (special prices, returns, rebates) and V98 (costed lines). V98 recorded '
        'past sales at their standard cost: 6,859 lines, GHS 124,306,325.69 against GHS 124,306,326.05 posted, the difference being rounding.',
        '<b>Not yet run:</b> the older browser test suite, against these four phases.'])
    s.append(Spacer(1, 4))
    s.append(callout('Status', 'Complete and tested on the development system. It goes to the team test site with the next release, once that is approved.'))
    s.append(KeepTogether([P('Trying it yourself', H2), P('On the development system, with the shared test password:'), table(['SIGN IN AS', 'TRY'], [
        ['officer', 'Open a customer in Finance → Customers and see it wait as Pending. Ask for a credit note on an invoice.'],
        ['salesmanager', 'Review the customer, special prices and credit notes. Set up a volume rebate. Open Sales → Profitability.'],
        ['manager', 'Approve them in Finance → Approvals. Record Golden Cement’s exemption in Prices and tax. Open Finance → Profitability.'],
        ['salesofficer', 'Ask for a special price on an open order. Try Sales → Profitability: it should send you back.'],
        ['finishedgoods', 'Receive an approved return in Warehouse → Returns.'],
        ['weighbridge', 'Let a dispatched truck out: the gate shows its invoice number.'],
        ['cashier', 'Record a receipt with withholding for a construction customer, and try one for a distributor.'],
    ], [96, FW - 96], first_bold=True)]))
    s.append(P('Before it goes live', H2))
    s += bullets([
        'Check every customer’s category, tax class and withholding flag after the release moves them across.',
        'Record Golden Cement’s GRA exemption certificate, if it holds one.',
        'Keep monthly production reports up to date, so the weighted average reflects real costs; until then the standard cost is used.',
        'Set up rebate agreements for the distributors who have them.',
        'Decide the four open points in section 10.'])

    # 13 glossary
    sec = section(13, 'glossary', 'Terms', 'Terms used')
    s.append(KeepTogether(sec[1:] + [table(['TERM', 'MEANING'], [
        ['Waybill', 'The delivery note for a truck: the actual bags or net weight loaded.'],
        ['Net weight', 'Loaded (gross) weight less empty (tare) weight.'],
        ['Cost of sales (COGS)', 'The production cost of the cement that was sold and dispatched.'],
        ['Weighted average cost', 'The value of the cement in the store divided by its tonnes, updated as cement is made, sold and returned.'],
        ['Standard cost', 'The month’s production cost a tonne, kept to compare against the actual.'],
        ['WHT', 'Withholding tax: deducted by some customers when they pay, and claimed back from GRA with the certificate.'],
        ['GCGL exemption', 'Golden Cement’s GRA certificate that stops customers withholding tax while it’s valid.'],
        ['Trade receivables', 'What customers owe (the receivables control account); each customer’s share is their sub-ledger.'],
        ['Customer deposits', 'Money paid in before invoicing, or credit owed back to a customer, held until applied.'],
        ['Credit note', 'A correction that lowers what a customer owes: a part credit, a void, a return or a rebate.'],
        ['Volume rebate', 'A reward per tonne for reaching an agreed tonnage in a month or quarter.'],
        ['E-VAT', 'GRA’s electronic VAT system, which signs each invoice and gives it a QR code.'],
    ], [112, FW - 112], first_bold=True)]))
    return s


def build(path):
    doc = BaseDocTemplate(str(path), pagesize=A4, leftMargin=ML, rightMargin=MR, topMargin=MT, bottomMargin=MB,
                          title='Sales Module suggestions: Finance & Billing completion report', author='MadsoftTech',
                          subject='What Finance & Billing built from the Sales Module suggestions. 23 December 2026.',
                          creator='Golden Cement project documentation')
    frame = Frame(ML, MB, FW, H - MT - MB, id='f', leftPadding=0, rightPadding=0, topPadding=0, bottomPadding=0)
    doc.addPageTemplates([PageTemplate('cover', [frame], onPage=cover), PageTemplate('body', [frame], onPage=later)])
    doc.build(story())
    return doc.page


TOTAL[0] = build(args.output)       # first pass: learn the page count and section pages
TOTAL[0] = build(args.output)       # second pass: draw them
print(args.output, TOTAL[0], 'pages', SECTIONS)
