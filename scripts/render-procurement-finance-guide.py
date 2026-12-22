#!/usr/bin/env python3
"""Render the team workflow guide. Requires reportlab; writes a standalone PDF to Downloads."""
from pathlib import Path
from xml.sax.saxutils import escape
import math
import argparse
from reportlab.pdfgen import canvas
from reportlab.lib import colors
from reportlab.lib.styles import ParagraphStyle
from reportlab.platypus import Paragraph
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont

parser=argparse.ArgumentParser()
parser.add_argument('--output',type=Path,default=Path.home()/'Downloads/Golden Cement - Procurement to Finance - Team Workflow Guide - 22 Dec 2026.pdf')
args=parser.parse_args();args.output.parent.mkdir(parents=True,exist_ok=True)
W,H=1280,800;TOTAL=22
BG='#FAF8F2';INK='#1E3533';MUTED='#5F716D';GOLD='#A47730';PALE='#F3E8D2';LINE='#DDDCD1';WHITE='#FFFFFF';GREEN='#27745E';MINT='#E8F1EB';BLUE='#3C647D';ICE='#EAF0F5';RED='#A15C3C';BLUSH='#F8EDE5'
fontroot=Path('/System/Library/Fonts/Supplemental')
for name,file in [('Body','Arial.ttf'),('Bold','Arial Bold.ttf')]:pdfmetrics.registerFont(TTFont(name,str(fontroot/file)))
pdfmetrics.registerFontFamily('Body',normal='Body',bold='Bold')
c=canvas.Canvas(str(args.output),pagesize=(W,H),pageCompression=1)
c.setTitle('Golden Cement | Procurement to Finance | Team Workflow Guide')
c.setAuthor('MadsoftTech');c.setCreator('Golden Cement team workflow documentation');c.setSubject('Requisition, sourcing, purchase orders, receiving, invoices, approvals, settlement and bank matching. Verified local workflow, 22 December 2026.')

def col(v):return colors.HexColor(v)
def box(x,y,w,h,fill=WHITE,stroke=LINE,r=15):
 c.setFillColor(col(fill));c.setStrokeColor(col(stroke or fill));c.setLineWidth(.8);c.roundRect(x,H-y-h,w,h,r,stroke=bool(stroke),fill=1)
def para(s,x,y,w,size=14,color=INK,bold=False,maxh=None):
 st=ParagraphStyle('p',fontName='Bold' if bold else 'Body',fontSize=size,leading=size*1.37,textColor=col(color))
 p=Paragraph(s,st);_,h=p.wrap(w,1500)
 if maxh is not None and h>maxh+.1:raise ValueError(f'Text overflow ({h:.1f}>{maxh}): {s[:100]}')
 p.drawOn(c,x,H-y-h);return h

def label(s,x,y,color=GOLD,size=10):return para(escape(s.upper()),x,y,1160,size,color,True)
def rule(x,y,x2,y2,color=LINE,width=1):
 c.setStrokeColor(col(color));c.setLineWidth(width);c.line(x,H-y,x2,H-y2)
def arrow(x,y,x2,y2,color=GOLD):
 rule(x,y,x2,y2,color,1.5);a=math.atan2(y2-y,x2-x)
 for d in [-.45,.45]:rule(x2,y2,x2-7*math.cos(a+d),y2-7*math.sin(a+d),color,1.5)
def circle(n,x,y,color=GOLD):
 c.setFillColor(col(color));c.circle(x,H-y,17,fill=1,stroke=0);para(str(n),x-11,y-11,25,15,WHITE,True)
def base(n,section,title,sub):
 c.bookmarkPage(f'page-{n}');c.addOutlineEntry(f'{n:02d}. {title}',f'page-{n}',level=0)
 c.setFillColor(col(BG));c.rect(0,0,W,H,fill=1,stroke=0)
 label('GOLDEN CEMENT  /  SMARTPROSYS',44,25,INK)
 para('TEAM WORKFLOW  •  22 DECEMBER 2026',920,25,316,9,MUTED,True)
 rule(44,53,1236,53,GOLD)
 label(section,44,76)
 para(title,44,100,1190,32,INK,True,maxh=48)
 para(sub,44,150,1180,13,MUTED,maxh=40)
 rule(44,750,1236,750)
 para('PROCUREMENT → OPERATIONS → FINANCE  |  TEAM REFERENCE',44,765,950,8,MUTED,True)
 para(f'{n:02d} / {TOTAL}',1165,764,70,10,GOLD,True)

def card(x,y,w,h,tag,title,body,accent=GOLD,fill=WHITE):
 box(x,y,w,h,fill);rule(x+19,y+20,x+19,y+h-20,accent,3)
 para(escape(tag.upper()),x+35,y+18,w-55,9,accent,True,maxh=28)
 th=para(title,x+35,y+43,w-55,18,INK,True,maxh=56)
 para(body,x+35,y+52+th,w-55,13,MUTED,maxh=h-th-69)

def strip(title,body,color=INK,fill=PALE,y=656):
 box(44,y,1192,77,fill,fill,13);para(title,64,y+14,1150,14,color,True,maxh=25);para(body,64,y+39,1150,12,MUTED,maxh=34)
def screen(path,text,x=44,y=611,w=1192):
 box(x,y,w,34,WHITE,LINE,9);para('OPEN  '+escape(text),x+12,y+8,w-24,10,BLUE,True,maxh=22)
 c.linkURL('http://localhost:3000'+path,(x,H-y-34,x+w,H-y),relative=0,thickness=0)
def end():c.showPage()
def rows(items,x=44,y=207,w=1192,h=69):
 for i,(tag,title,copy) in enumerate(items):
  yy=y+i*h;box(x,yy,w,h-9,WHITE);circle(tag,x+28,yy+25);para(title,x+58,yy+11,285,13,INK,True,maxh=40);para(copy,x+350,yy+11,w-371,12,MUTED,maxh=43)
def table(headers,data,widths,x=44,y=205,rowh=56):
 total=sum(widths);box(x,y,total,36,INK,INK,8);xx=x
 for s,w in zip(headers,widths):para(s,xx+12,y+10,w-22,10,WHITE,True,maxh=22);xx+=w
 for i,row in enumerate(data):
  yy=y+41+i*rowh;box(x,yy,total,rowh-5,WHITE if i%2==0 else '#F2F3ED',None,7);xx=x
  for j,(s,w) in enumerate(zip(row,widths)):
   para(s,xx+12,yy+10,w-22,11,INK if j==0 else MUTED,j==0,maxh=rowh-16);xx+=w

# 01
base(1,'THE COMPLETE BUY-TO-PAY JOURNEY','One purchase. One connected record.','A practical visual guide: who acts, where they go, what moves the record forward, and how the team confirms completion.')
box(44,206,1192,111,INK,INK)
para('A purchase order starts the supply process.',70,227,1120,25,WHITE,True)
para('Accepted deliveries start Finance’s invoice work. Payment is complete only when the bill is settled and the bank evidence is matched.',70,269,1100,15,'#D9E4DC',maxh=48)
steps=[('01','Request','State the need'),('02','Approve','GM authorizes buying'),('03','Order + book','Issue the PO; schedule its truck'),('04','Receive','Accept goods or services'),('05','Invoice','Finance records the supplier bill'),('06','Approve bill','Finance manager reviews'),('07','Pay','Two signatures, then transfer'),('08','Match + close','Bank evidence and ledger checks')]
for i,(tag,title,body) in enumerate(steps):
 r,k=divmod(i,4);xx=44+k*304;yy=341+r*141
 card(xx,yy,280,124,tag,title,body,GREEN if i>=4 else GOLD)
 if k<3:arrow(xx+282,yy+61,xx+301,yy+61)
strip('The handoff to remember','ISSUED PO → APPOINTMENT → GATE → ACCEPTED RECEIPT (GRNI) → MATCHED INVOICE → POSTED BILL → PAYMENT → BANK MATCH')
end()
# 02
base(2,'OWNERSHIP MAP','Who hands the work to whom?','Follow the numbered path. Roles change at the handoff; the purchase references remain connected.')
lanes=['Requester','General Manager','Procurement','Receiving team','Finance officer','Finance approvers']
for i,name in enumerate(lanes):
 yy=207+i*68;box(44,yy,1192,61,WHITE if i%2==0 else '#F0F1EB',None,8);para(name,58,yy+20,153,12,INK,True)
node=[(0,0,'1 · Requisition'),(1,1,'2 · GM review'),(2,2,'3 · Quotes'),(3,2,'4 · PO + booking'),(4,3,'5 · Acceptance'),(5,4,'6 · Invoice'),(6,5,'7 · Bill review'),(7,4,'8 · Run prepared'),(8,5,'9 · Two signatures'),(9,4,'10 · Pay + match')]
positions=[]
for cl,r,name in node:
 xx=214+cl*101;yy=207+r*68+9;positions.append((xx+47,yy+21));box(xx,yy,95,44,MINT if r>=4 else PALE,None,8);para(name,xx+7,yy+6,81,10,INK,True,maxh=34)
for a,b in zip(positions,positions[1:]):arrow(a[0]+45,a[1],b[0]-45,b[1],GOLD)
strip('Two approval streams','The GM approves purchasing decisions. Finance approves the bill and payment run; the GM’s requisition approval does not replace those controls.')
end()
# 03
base(3,'ROLES & PAGES','The team’s navigation map','Use the role assigned to the job. These are local demo usernames; passwords are intentionally excluded from this shareable guide.')
table(['RESPONSIBLE ROLE','LOCAL USER','WHERE THEY WORK','WHAT THEY OWN'],[
['Requester / department','Assigned staff account','Procurement → Requisitions','Need, quantities, justification'],
['General Manager','gm','Management / Procurement','Requisition approval; PO approval when required'],
['Procurement officer','procurement','Requisitions, Quotes, POs, Supplier deliveries','Supplier sourcing, PO issue, non-weighed acceptance'],
['Weighbridge operator','weighbridge','Plant operations → Gate / Weighbridge','Truck identity, supplier, material and two weights'],
['Warehouse / raw materials','warehouse / rawmaterials','Plant operations → Warehouse','Stock visibility, offloading and stores work'],
['Finance officer','officer','Payables; Banking; Reports','Invoice entry, payment batch, payment evidence, bank match'],
['Finance manager','manager','Finance → Approvals','Bill review, payment signature, tax-profile controls'],
['Executive','executive','Finance → Approvals','Second payment-run signature under the current policy'],
], [205,170,362,455],rowh=50)
strip('Role boundaries','Procurement does not approve Finance bills or mark payments paid. Warehouse access does not grant Procurement receiving or Finance permissions.')
end()
# 04
base(4,'STAGE 01  /  REQUEST & AUTHORIZE','Requisition: explain what the plant needs','The requisition records the business need. It is the starting point for the GM’s purchasing approval.')
card(44,212,382,269,'Requester','Create the requisition','Choose the department, category and stock item where applicable. Enter quantities, unit, estimated price, required date and the reason for purchase. Attach supporting information.')
card(449,212,382,269,'General Manager','Review the need','Check purpose, quantities, urgency, estimated cost and budget. Approve to buy, return for correction, or reject with a reason. The system prevents users approving their own requests.')
card(854,212,382,269,'Procurement','Take the approved request','An approved requisition becomes available for buying. Procurement starts sourcing quotations or uses the permitted direct-purchase route with the required justification.')
box(44,505,1192,85,INK,INK)
para('SUBMITTED',65,530,180,16,WHITE,True);arrow(245,548,294,548,'#D0B579');para('APPROVED',311,530,180,16,WHITE,True);arrow(496,548,549,548,'#D0B579');para('ORDERED',568,530,180,16,WHITE,True);arrow(752,548,805,548,'#D0B579');para('DONE / DELIVERED',823,530,360,16,WHITE,True)
screen('/procurement/requisitions','Procurement → Requisitions')
strip('Explain it to the team','“The GM has approved the need to purchase. Procurement can now arrange the supplier and order; this is not yet a supplier bill.”')
end()
# 05
base(5,'STAGE 02  /  SOURCE THE SUPPLIER','Quotations make the buying decision traceable','Procurement keeps the supplier choice, prices and reasons with the approved requisition.')
rows([('1','Request quotations','Select suppliers and send a request with the required items and response date.'),('2','Record supplier responses','Capture offered prices, currency, validity and delivery terms. Keep the quotation documents attached.'),('3','Compare the offers','Review price and suitability. If fewer quotations than required arrive, or a higher-priced offer is selected, give the required reason.'),('4','Award or use direct purchase','Choose the supplier. A direct purchase must follow the configured threshold / urgency rules and provide justification where required.'),('5','Prepare the PO','Carry the chosen supplier and prices into the order. Confirm delivery terms, quantities, currency and material references.')],h=76)
screen('/procurement/quotes','Procurement → Quotes')
strip('The control is the explanation','Do not invent quotations to meet a count. Record the actual responses and explain justified exceptions through the supported route.')
end()
# 06
base(6,'STAGE 03  /  PURCHASE ORDER','Approved, issued, received: three different states','A PO is the instruction to the supplier. Issuing it does not create an accepted delivery or a Finance invoice.')
card(44,212,382,279,'Prepare','Confirm the order','Review supplier, material, quantity, unit price, tax, currency, FX rate, delivery site and due date. The receiving method determines how the delivery reaches Finance.')
card(449,212,382,279,'Approve when required','Complete the PO decision','Orders that require GM review must be approved before issue. A requisition approval and a PO approval are separate decisions; the system applies the configured purchasing rules.')
card(854,212,382,279,'Issue','Release the PO to the supplier','Issue the approved PO and share its document. For supplier goods, book its truck before arrival. Store acceptance or a completed booked weighbridge receipt then moves it toward receiving.')
box(44,514,1192,77,MINT,MINT);para('APPROVED = may issue     •     ISSUED = waiting for delivery     •     RECEIVED = accepted quantity fulfilled',65,535,1150,15,GREEN,True,maxh=45)
screen('/procurement/orders','Procurement → Purchase orders')
strip('Finance’s start condition','A PO enters Purchase invoices → To record only when it has accepted, uninvoiced delivery lines.')
end()
# Supplier appointment additions
base(7,'STAGE 04  /  PLAN THE INBOUND TRUCK','Book the supplier delivery before arrival','Procurement owns the inbound appointment. It belongs to an issued PO line; company collection trips keep their existing company-truck appointment flow.')
card(44,212,382,351,'Procurement','Schedule the delivery','Open the issued PO and choose Book supplier delivery, or use Supplier deliveries.<br/><br/>Select the PO line and expected maximum quantity. Enter truck registration, driver name / phone and an arrival window of up to 24 hours.<br/><br/>Existing active bookings reserve their quantities so the same PO cannot be overbooked.')
card(449,212,382,351,'Supplier / driver','Carry the appointment reference','Download the appointment QR / PDF and share it through the team’s normal channels.<br/><br/>It identifies the PO, supplier, item, quantity, truck, driver and time window.<br/><br/>It is a reference for checking the live booking, not permission to enter after cancellation or outside its clearance conditions.',BLUE,ICE)
card(854,212,382,351,'Exceptions','Handle unplanned arrivals','For an unscheduled arrival, enter the reason when booking. For a late / early existing booking, request an arrival exception.<br/><br/>A different GM or operations supervisor approves it. The gate operator cannot self-authorize it. Approval is recorded with name and time and is valid for 24 hours.',GREEN,MINT)
screen('/procurement/delivery-appointments','Procurement → Supplier deliveries; Purchase orders → Book supplier delivery')
strip('What the appointment does','SCHEDULED → ARRIVED → RECEIVED → COMPLETED. Cancel unused bookings to release their reserved PO quantities; a changed truck is cancelled and rebooked.')
end()
base(8,'STAGE 05  /  CONTROL THE GATE','Identify the expected truck and let the right load in','The gate checks the supplier booking independently of Finance. An appointment does not create an invoice, stock receipt or payment.')
rows([('1','Find the booked arrival','Open Gate and scan / enter the appointment reference or search the truck registration. Expected supplier deliveries links to the arrival schedule.'),('2','Verify the real truck and driver','Compare the plate and driver identity with the booking. Confirm supplier, intended PO, material and quantity shown on screen.'),('3','Check its clearance','The booking must be scheduled and the PO still open. Normal entry allows 30 minutes either side of the arrival window; an approved exception handles other timing.'),('4','Confirm entry','Choose Confirm truck and let in. The gate pass retains the appointment and PO reference. Cancelled, already used, wrong-truck or uncleared bookings are refused.'),('5','Clear receipt before exit','Raw material trucks need a valid completed weighing. Store trucks need their booked receiving record. Gate exit then completes the appointment visit.')],h=76)
screen('/operations/gate','Plant operations → Gate → arrival clearance / Expected supplier deliveries')
strip('No appointment at arrival','Keep the delivery pending. Procurement creates the PO-linked booking and requests an unscheduled-arrival exception; a different authorized supervisor approves before admission.')
end()

# 07
base(9,'STAGE 06  /  THREE RECEIVING PATHS','Receiving depends on what was purchased','All paths produce evidence of what was accepted. Rejected or voided quantities must not be invoiced.')
card(44,212,382,351,'A · Weighed raw materials','Complete the weighbridge ticket','Book the truck against the issued PO, then admit it on that appointment. Loaded gross minus empty tare gives the net receipt. Both weights must be complete. Stock and receipt reference the booking’s exact PO line.',BLUE,ICE)
card(449,212,382,351,'B · Store deliveries','Record what the store accepted','For a supplier truck, select its arrived appointment in Procurement → Receiving. Record delivered / rejected quantities and the delivery note. Accepted stock enters inventory. A priced delivery books GRNI at the PO price. Receipt completion clears the truck for gate exit.',GOLD,WHITE)
card(854,212,382,351,'C · Services','Confirm the service was delivered','Procurement → Receiving records service acceptance against the service order. Attach the completion / acceptance evidence. Finance invoices the accepted service; this does not create physical stock.',GREEN,MINT)
screen('/procurement/receiving','Procurement → Receiving: To be delivered / Delivered / Weighbridge')
strip('Partial receiving is supported','If 30 of 150 tonnes are accepted, Finance can invoice those 30 tonnes. The remaining 120 tonnes stay on the PO for later delivery.')
end()
# 08
base(10,'RAW MATERIALS  /  TRUCK TO RECEIPT','Two weights turn a truck visit into invoice evidence','After booked gate entry, stock receipt is automatic when both weights and the booking match. Warehouse staff monitor receipt; no separate mandatory confirmation click is needed.')
items=[('1','Appointment + gate','Book the PO line before arrival. Gate scans the appointment reference or searches the plate, verifies the driver and admits that scheduled truck.'),('2','Loaded weight','Weigh the loaded truck: gross weight. Identify the same active supplier and material as the purchase order.'),('3','Offload','The truck offloads the material. Warehouse and quality teams follow their operational checks.'),('4','Empty weight','Record the empty truck’s tare weight. Net kilograms = gross − tare; tonnes = net kg ÷ 1,000.'),('5','Automatic handoff','Stock receipt and Finance GRN are created against the appointment. The booked PO / line wins over older matching orders; currency and PO references carry through.'),('6','Verify the link','Verify the appointment, PO and ticket in Supplier deliveries / Receiving. Complete the truck’s gate exit after receipt; it remains linked for Finance review.')]
rows(items,h=65)
screen('/operations/weighbridge','Plant operations → Weighbridge; Warehouse → Material trucks',y=611)
strip('Matching safeguards','An unbooked truck, identity mismatch, missing weight or quantity above the booking / PO prevents stock receipt. Weights are retained for controlled resolution.')
end()
# 09
base(11,'FINANCE HANDOFF  /  PURCHASE INVOICES','Why “To record” may be empty','This queue is a list of accepted deliveries awaiting a supplier invoice. It is not a register of every issued purchase order.')
card(44,212,586,180,'Check 1','Was the PO issued?','Issue the PO, then book the supplier truck. A booked or issued order alone still has no accepted quantity for Finance to invoice.')
card(650,212,586,180,'Check 2','Was anything accepted?','An issued PO with zero accepted quantity has nothing for Finance to invoice. Complete receiving or the two weighbridge weights.')
card(44,412,586,180,'Check 3','Was the delivery already invoiced?','Open Recorded to inspect the linked bill and its payment status. A delivery cannot be reserved by two active Procurement invoices.')
card(650,412,586,180,'Check 4','Is the receipt valid and linked?','Check the appointment, supplier, material, quantity and PO link. Voided or wholly rejected deliveries are excluded; a booked receipt cannot be reassigned to another PO.')
screen('/finance/payables/purchase-invoices','Finance → Payables → Purchase invoices → To record')
strip('Your current example','PO-2026-000009 was issued for 150 t of Gypsum with 0 t accepted at the audit. Its absence from To record is the expected receiving control.')
end()
# 10
base(12,'STAGE 07  /  FINANCE OFFICER','Record the supplier’s invoice once','Finance uses Procurement’s supplier, PO, currency, agreed FX rate and selected accepted delivery lines.')
rows([('1','Open the purchase order','In Purchase invoices → To record, open the PO and choose Record invoice.'),('2','Select accepted deliveries','Select only the deliveries covered by this invoice. A single PO may be invoiced across partial deliveries.'),('3','Enter the supplier document','Enter the actual invoice number, date, printed total including tax and unit prices. Attaching the scan is required; the supplier needs a TIN on file.'),('4','Review the match','Compare PO price, accepted quantity and invoice total. A mismatch is saved On hold with its reasons: Check again once corrected, or Reject to free the deliveries.'),('5','Record and trace','The invoice creates one linked Finance bill. Open that bill to review approval, tax, attachments and its linked supplier-delivery appointment.')],h=76)
screen('/finance/payables/purchase-invoices','Finance → Payables → Purchase invoices')
strip('Duplicate / tax safeguards','Existing active supplier invoice numbers and already invoiced delivery lines are refused. A supplier tax-profile change must not silently produce a different Finance liability.')
end()
# 11
base(13,'STAGE 08  /  BILL REVIEW','The matched bill becomes the liability','A bill Procurement matched to its order and delivery posts at once; a mismatch is held. Bills entered in Finance wait for the finance manager, and Procurement bills do too when that setting is on.')
card(44,212,382,324,'Finance officer','Review the bill pack','Check supplier and invoice reference, PO / GRN links, accepted quantities, account mapping, currency / FX, tax and attachments. Follow Open approval request from the bill.',BLUE,ICE)
card(449,212,382,324,'Finance manager','Approve or reject','Approve the supported liability or reject with an explanation. The requester cannot approve their own request. Approval posts the bill to the ledger; it does not itself pay the supplier.',GREEN,MINT)
card(854,212,382,324,'Matching exception','Resolve an on-hold bill','Use a corrected invoice, supplier credit note, or manager-approved PO-amendment reference as applicable. A held bill must be resolved before normal approval.',RED,BLUSH)
box(44,553,1192,39,WHITE);para('Bill states: DRAFT → PENDING_APPROVAL → POSTED → PART_PAID / PAID   |   Exceptions: ON_HOLD, REJECTED, VOID',62,563,1150,12,INK,True,maxh=25)
screen('/finance/payables/bills','Finance → Payables → Supplier bills; Finance → Approvals')
strip('If the invoice is rejected or void','Open the original Procurement invoice and release its deliveries for replacement with a reason. Keep the original bill and documents; record the corrected invoice through To record.')
end()
# 12
base(14,'SETTLEMENT CHECK  /  BEFORE THE RUN','Pay what remains after credits and advances','Finance checks the supplier’s complete position before preparing a payment batch.')
card(44,212,382,229,'Supplier credit','Reduce the liability','Record and approve the supplier’s credit note. A pending credit holds the bill out of a new run until the amount owed is settled.',GREEN,MINT)
card(449,212,382,229,'Supplier advance','Apply money already paid','Review unapplied paid advances for the same supplier and currency. Apply an eligible advance to the bill before preparing the balance for payment.',BLUE,ICE)
card(854,212,382,229,'Withholding','Separate supplier cash and WHT','WHT depends on the supplier’s configured profile and valid exemption evidence. Payment records the supplier’s net cash and the tax withheld separately.')
box(44,465,1192,126,INK,INK)
para('Remaining bill balance = total − paid / applied − approved credits',70,486,1120,23,WHITE,True,maxh=40)
para('Payment to supplier = amount being settled − withholding still due. WHT remains a tax liability, not an extra supplier payment.',70,535,1110,14,'#D9E4DC',maxh=42)
screen('/finance/payables/advances','Payables → Advances and credits; Supplier bills → Apply advance')
strip('Use the system’s configured tax profile','The guide describes application behavior, not a universal tax rate. Finance manager controls tax classification and exemption details.')
end()
# 13
base(15,'STAGE 09  /  PAYMENT BATCH','Prepare the run, then collect both signatures','Under the current policy the Finance manager and Executive sign before payment confirmation is allowed.')
card(44,212,382,307,'Finance officer','Prepare the batch','Open Payment runs → New payment run. Choose payment date and eligible posted bills. Review currencies, net cash, WHT and any advance warnings. Prepare, then Submit for approval.')
card(449,212,382,307,'Finance manager','First signature','Open the approval request and review the batch. Sign as the required Finance approver. One signature alone leaves the two-signature run pending.',GREEN,MINT)
card(854,212,382,307,'Executive','Second signature','Review and co-sign the same request. Once the required signatures are complete, the run becomes Approved and its items may be confirmed paid.',BLUE,ICE)
box(44,542,1192,50,WHITE);para('DRAFT  →  PENDING_APPROVAL  →  APPROVED  →  PROCESSING  →  COMPLETED',66,557,1140,17,INK,True,maxh=28)
screen('/finance/payables/runs','Finance → Payables → Payment runs; Finance → Approvals')
strip('Avoid duplicate reservations','Bills already in an active run or waiting for a supplier credit decision are unavailable. Cancel an incorrect draft to free its bills; withdraw a pending request through Approvals.')
end()
# 14
base(16,'STAGE 10  /  PAYMENT CONFIRMATION','Record the transfer that actually happened','Mark paid records a payment and its reference in Finance. The local demo used simulated references; those were not real bank transfers.')
card(44,212,586,221,'Finance officer','Confirm each supplier transfer','In an approved run, open the item and choose Mark paid. Enter the bank / mobile-money reference. Use real transfer evidence in live operations; never invent a reference to clear a bill.')
card(650,212,586,221,'System','Update the connected records','The payment posts to the ledger, records WHT, reduces the bill balance and updates the supplier’s position. Foreign-currency payments use the payment-date FX rate and record exchange differences.',GREEN,MINT)
box(44,458,1192,133,INK,INK);para('A completed run means every item is marked paid.',69,479,1130,25,WHITE,True,maxh=42);para('The Procurement invoice then reflects the paid Finance bill. Bank matching remains the separate check that the statement agrees with the recorded cash movement.',69,530,1110,15,'#D9E4DC',maxh=46)
screen('/finance/payables/runs','Finance → Payables → Payment runs → open approved run → Mark paid')
strip('What to show the team','Payment reference, supplier, currency, gross settlement, WHT, net transfer, bill status and remaining balance should all tell the same story.')
end()
# 15
base(17,'STAGE 11  /  BANK EVIDENCE & CLOSE','Match the statement; do not pay the bill twice','The bank match connects an existing supplier payment to the bank statement. It does not create another supplier-payment journal.')
rows([('1','Import the statement','Finance → Banking: choose the correct bank account and import the statement using the supported CSV column mapping.'),('2','Review money-out lines','Filter outgoing transactions. Check statement date, currency, amount and bank reference against the completed payment run.'),('3','Match the recorded payment','Use the outgoing-payment match to select eligible paid bills / advances. The bank account and currency must agree; the selected net payments must reconcile to the line.'),('4','Resolve differences','Do not force a duplicate or mismatched transfer through. Investigate bank fees, dates, amounts, missing references and previously matched payments.'),('5','Check the reports','Review supplier statement, outstanding supplier payments, payables tie-out, GRNI and applicable tax reports. Resolve differences before the Finance close process.')],h=76)
screen('/finance/banking','Finance → Banking; Reports → Outstanding supplier payments / Payables tie-out')
strip('Separate meanings of “closed”','PO fulfilled / closed = purchasing complete. Bill paid = supplier liability settled. Bank matched = statement evidence reconciled. Period close is a further Finance control.')
end()
# 16
base(18,'WHEN A RECORD DOES NOT MOVE','Find the missing handoff','Start with the record’s current status. Use the supported recovery route and preserve the history.')
table(['WHAT YOU SEE','WHAT IT MEANS','NEXT ACTION'],[
['Issued PO; empty To record','No accepted, uninvoiced delivery exists.','Complete receiving; check both weights for raw material.'],
['Truck / ticket not cleared','Appointment, supplier, material, timing or quantity differs.','Resolve the booking / exception; Gate must admit the correct truck before receipt.'],
['Invoice on hold','Supplier invoice differs from the PO / accepted quantities.','Purchase invoices → On hold: Check again after correcting, or Reject.'],
['Bill on hold','Finance matching found a variance.','Correct invoice, obtain credit note, or use manager PO-amendment release.'],
['Rejected / void invoice','Its old delivery reservation must be explicitly released.','Purchase invoices → Recorded → Release deliveries for replacement.'],
['Bill absent from payment picker','Not posted, settled, in an active run, or pending a credit.','Resolve the relevant approval / reservation; refresh and select again.'],
['Run stuck in pending approval','A required signature has not been completed.','Open approval request; Finance manager and Executive review.'],
['Bill paid but bank line unmatched','Settlement and bank matching are separate steps.','Import / review the statement and match the existing supplier payment.'],
],[266,425,501],rowh=50)
strip('Do not bypass the business fact','Never mark an undelivered PO received, approve without review, or mark a transfer paid solely to make a queue disappear.')
end()
# 17
base(19,'REAL APP REFERENCES  /  LOCAL DEMO','Two records that explain the entire handoff','These are local test records reviewed on 22 December 2026. Simulated payments are explicitly labelled.')
card(44,212,586,354,'Your Gypsum order','PO-2026-000009','Order: 150 tonnes of Gypsum.<br/><br/>Audit status: Issued; 0 tonnes accepted; no receipts.<br/><br/>Receiving method: Weighbridge.<br/><br/>Next: book the supplier truck with its real registration, driver and arrival window. Admit it at the gate and complete weighing. Finance then invoices the accepted quantity.',BLUE,ICE)
card(650,212,586,354,'Completed demonstration','PR-2026-000003','Four sample Procurement invoices were created: DEMO-PO-2026-000001, 000002, 000005 and 000006.<br/><br/>Six bills were approved. Ten simulated payments were completed with both required run signatures.<br/><br/>References begin DEMO-SIMULATED-. Procurement reflects Paid / zero balance. Bank statements for these simulated transfers were not imported.',GREEN,MINT)
screen('/procurement/orders?open=01a29b74-1cb4-70a4-b4bc-ab99205bd9b1','Procurement → Purchase orders → PO-2026-000009',44,611,586)
screen('/finance/payables/runs?open=01a29b80-d44f-729d-9461-51d969077561','Finance → Payment runs → PR-2026-000003',650,611,586)
strip('Use the records to explain the difference','An issued order can legitimately wait for receiving while previously received orders are already invoiced and paid. The empty queue is not evidence of lost POs.')
end()
# 18
base(20,'TEAM WALKTHROUGH  /  PRESENTER RUNBOOK','Show these pages in this order','A 25–30 minute walkthrough. Explain the business fact, show its record, then point to the next responsible role.')
table(['TIME','SIGN IN / PAGE','WHAT TO SHOW AND SAY'],[
['0–3 min','Requester / GM → Requisitions','“This is the need, justification, budget and GM decision. Approval authorizes buying.”'],
['3–6 min','procurement → Quotes','“We compare supplier offers and explain any permitted purchasing exception.”'],
['6–9 min','procurement → Purchase orders','“Issue the PO, book the supplier truck and share its QR reference. Issued is not Received.”'],
['9–13 min','weighbridge / warehouse → Operations','“Gate checks the appointment. Both weights produce a receipt on its booked PO line.”'],
['13–16 min','officer → Purchase invoices','“Only accepted, uninvoiced delivery lines appear. Record the actual supplier invoice here.”'],
['16–19 min','manager → Supplier bill / Approvals','“A matched Procurement bill is already posted: check its pack and match. Bills entered in Finance post when approved here.”'],
['19–23 min','officer / manager / executive → Payment runs','“Prepare the batch, obtain both signatures, then record payment evidence.”'],
['23–28 min','officer → Banking / Reports','“Match the cash movement to the statement, then verify balances and tax schedules.”'],
],[104,351,737],rowh=50)
strip('Presenter prompt','At every screen ask: Who owns this step? What evidence do they enter? What status changes? Where does the next person pick it up?')
end()
# 19
base(21,'PLAIN-ENGLISH GLOSSARY','The terms the team will hear','Use the business explanation before the abbreviation. The examples describe this application’s workflow.')
terms=[('REQ','Requisition','The department’s request to buy something, with its need, quantity and estimate.'),('PO','Purchase Order','The approved order issued to a supplier: what to supply, how much and on which terms.'),('GRN','Goods Received Note','The receipt record showing goods received; Finance matches invoices to its quantities.'),('GRNI','Goods Received Not Invoiced','The control account for valued goods received before their supplier invoice is posted.'),('AP','Accounts Payable','The supplier liabilities Finance manages: what the business owes and settles.'),('WHT','Withholding Tax','Tax retained from the supplier settlement and recorded separately as tax payable.'),('VAT','Value Added Tax','The configured invoice tax; Finance records eligible input tax separately from net cost.'),('FX','Foreign Exchange','The exchange rate used to translate a foreign-currency receipt, bill or payment.'),('PPV','Purchase Price Variance','The difference between invoice price and the cost used for a valued receipt.'),('COGS','Cost of Goods Sold','The cost recognized for goods already sold or consumed; relevant to landed-cost allocation.')]
for i,(tag,title,body) in enumerate(terms):
 r,k=divmod(i,2);xx=44+k*606;yy=208+r*85
 box(xx,yy,586,76,WHITE);para(tag,xx+17,yy+13,72,17,GOLD,True);para(title,xx+98,yy+10,466,12,INK,True,maxh=24);para(body,xx+98,yy+31,466,11,MUTED,maxh=36)
strip('Useful distinction','GRN is the receiving document. GRNI is the accounting balance. A GRN can exist before it has a financial valuation.')
end()
# 20
base(22,'VERIFICATION & OPERATING CONTROLS','What was checked—and what completion means','The guide follows the implemented local application. It does not assume that an issued PO has been delivered or a recorded payment has appeared on a bank statement.')
card(44,212,382,337,'Automated checks','Connected transaction test','An isolated integration test follows requisition approval → PO issue → supplier appointment → gate entry → both weights → stock and booked PO receipt → gate exit → Finance approval → two signatures → payment → bank match.<br/><br/>The test checks no second journal is created by bank matching.',GREEN,MINT)
card(449,212,382,337,'Controls checked','Recovery and permissions','Checks passed: 333 backend tests, 193 frontend tests, TypeScript and production build.<br/><br/>Coverage includes booking reservations, timing / exception approval, supplier / material identity, raw and store receipts, cancellations, duplicates, tax / FX and module boundaries.<br/><br/>All seven workflow role logins were checked in the browser.',BLUE,ICE)
card(854,212,382,337,'Accounting policy','Read the current behavior','Priced store deliveries and weighed loads linked to a priced PO line post Dr inventory / Cr GRNI at the PO price; the bill clears GRNI with any PPV or FX difference. Other categories use the configured mapping.<br/><br/>Approval rules and supplier tax profiles remain configurable. Physical returns, PO amendments and period close must follow their operational controls.')
box(44,570,1192,73,INK,INK);para('Completion checklist',65,582,1120,16,WHITE,True);para('Booking and gate visit linked  •  Receipt accepted  •  Invoice approved  •  Settlement recorded  •  Statement matched  •  Ledger reconciled',65,611,1130,12,'#D9E4DC',maxh=26)
strip('Share this guide; demonstrate with labelled data','The local demo contains simulated invoices and payment references. Passwords are excluded. For live operation, use actual supplier documents and bank evidence.')
end()
c.save();print(args.output)
