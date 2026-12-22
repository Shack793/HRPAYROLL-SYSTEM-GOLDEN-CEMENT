#!/usr/bin/env python3
"""Render the buy-to-pay team guide: what each person does, where, and what happens next. Requires reportlab."""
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
parser.add_argument('--site',default='https://gc3.169-58-166-26.sslip.io',help='The site the guide links to')
args=parser.parse_args();args.output.parent.mkdir(parents=True,exist_ok=True)
SITE=args.site.rstrip('/');HOST=SITE.split('://',1)[-1]
W,H=1280,800;TOTAL=25;PAGE=[0]
BG='#FAF8F2';INK='#1E3533';MUTED='#5F716D';GOLD='#A47730';PALE='#F3E8D2';LINE='#DDDCD1';WHITE='#FFFFFF';GREEN='#27745E';MINT='#E8F1EB';BLUE='#3C647D';ICE='#EAF0F5';RED='#A15C3C';BLUSH='#F8EDE5'
fontroot=Path('/System/Library/Fonts/Supplemental')
for name,file in [('Body','Arial.ttf'),('Bold','Arial Bold.ttf')]:pdfmetrics.registerFont(TTFont(name,str(fontroot/file)))
pdfmetrics.registerFontFamily('Body',normal='Body',bold='Bold')
c=canvas.Canvas(str(args.output),pagesize=(W,H),pageCompression=1)
c.setTitle('Golden Cement | Buy-to-pay: how it all works | Team guide')
c.setAuthor('MadsoftTech');c.setCreator('Golden Cement team workflow documentation')
c.setSubject('Sign-in, roles, suppliers, requisitions, quotes, purchase orders, truck bookings, gate, weighbridge, receiving, invoices, bills, tax, approvals, payment runs and bank matching. 22 December 2026.')

def col(v):return colors.HexColor(v)
def box(x,y,w,h,fill=WHITE,stroke=LINE,r=15):
 c.setFillColor(col(fill));c.setStrokeColor(col(stroke or fill));c.setLineWidth(.8);c.roundRect(x,H-y-h,w,h,r,stroke=bool(stroke),fill=1)
def para(s,x,y,w,size=14,color=INK,bold=False,maxh=None):
 st=ParagraphStyle('p',fontName='Bold' if bold else 'Body',fontSize=size,leading=size*1.37,textColor=col(color))
 p=Paragraph(s,st);_,h=p.wrap(w,1500)
 if maxh is not None and h>maxh+.1:raise ValueError(f'Page {PAGE[0]}: text overflow ({h:.1f}>{maxh}): {s[:100]}')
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
 PAGE[0]=n;assert n<=TOTAL
 c.bookmarkPage(f'page-{n}');c.addOutlineEntry(f'{n:02d}. {title}',f'page-{n}',level=0)
 c.setFillColor(col(BG));c.rect(0,0,W,H,fill=1,stroke=0)
 label('GOLDEN CEMENT  /  SMARTPROSYS',44,25,INK)
 para('TEAM GUIDE  •  22 DECEMBER 2026',920,25,316,9,MUTED,True)
 rule(44,53,1236,53,GOLD)
 label(section,44,76)
 para(title,44,100,1190,32,INK,True,maxh=48)
 para(sub,44,150,1180,13,MUTED,maxh=40)
 rule(44,750,1236,750)
 para(f'BUY-TO-PAY: HOW IT ALL WORKS  |  {escape(HOST.upper())}',44,765,950,8,MUTED,True)
 para(f'{n:02d} / {TOTAL}',1165,764,70,10,GOLD,True)
def card(x,y,w,h,tag,title,body,accent=GOLD,fill=WHITE):
 box(x,y,w,h,fill);rule(x+19,y+20,x+19,y+h-20,accent,3)
 para(escape(tag.upper()),x+35,y+18,w-55,9,accent,True,maxh=28)
 th=para(title,x+35,y+43,w-55,18,INK,True,maxh=56)
 para(body,x+35,y+52+th,w-55,13,MUTED,maxh=h-th-69)
def strip(title,body,color=INK,fill=PALE,y=656):
 box(44,y,1192,77,fill,fill,13);para(title,64,y+14,1150,14,color,True,maxh=25);para(body,64,y+39,1150,12,MUTED,maxh=34)
def screen(path,text,x=44,y=611,w=1192):
 box(x,y,w,34,WHITE,LINE,9);para('OPEN  '+text,x+12,y+8,w-24,10,BLUE,True,maxh=22)
 c.linkURL(SITE+path,(x,H-y-34,x+w,H-y),relative=0,thickness=0)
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

# 01 ------------------------------------------------------------------ the journey
base(1,'BUY-TO-PAY  /  HOW IT ALL WORKS','From a request to a paid, matched supplier bill','Every step has one owner. Find your job on page 3, then follow your pages: each says where to click, what to enter and who picks the work up next.')
box(44,206,1192,111,INK,INK)
para('A purchase order starts the supply. An accepted delivery starts Finance’s work.',70,227,1120,23,WHITE,True,maxh=34)
para('The purchase is finished only when the supplier is paid and the payment is matched to the bank statement.',70,269,1100,15,'#D9E4DC',maxh=48)
steps=[('01','Request','A department states the need'),('02','Approve','The GM approves buying'),('03','Order and book','Order issued, truck booked'),('04','Receive','Weighed or counted on arrival'),('05','Invoice','Finance records the invoice'),('06','Bill','Matched posts; mismatch held'),('07','Pay','Run, two signatures, transfer'),('08','Match','Bank statement matched')]
for i,(tag,title,body) in enumerate(steps):
 r,k=divmod(i,4);xx=44+k*304;yy=341+r*141
 card(xx,yy,280,124,tag,title,body,GREEN if i>=4 else GOLD)
 if k<3:arrow(xx+282,yy+61,xx+301,yy+61)
strip('The chain to remember','REQUISITION → ORDER → TRUCK BOOKED → GATE → WEIGHED OR COUNTED → VALUED AT ORDER PRICE → INVOICE → BILL → PAID → BANK MATCHED')
end()

# 02 ------------------------------------------------------------------ sign in
base(2,'START HERE','Sign in and find your pages','Everything happens at one web address. Sign in with your job’s username: the left menu then shows only the pages that job uses.')
box(44,200,1192,118,INK,INK)
para('WEB ADDRESS',70,220,500,10,'#D0B579',True)
para(escape(HOST),70,243,640,26,WHITE,True,maxh=40)
para('Open it in Chrome or Edge and bookmark it.',70,284,640,12,'#D9E4DC')
c.linkURL(SITE,(44,H-318,700,H-200),relative=0,thickness=0)
rule(735,222,735,296,'#4A615E',1)
para('PASSWORD FOR EVERY TEST SIGN-IN',765,220,450,10,'#D0B579',True)
para('Cement@2026!',765,243,450,26,WHITE,True,maxh=40)
para('Usernames are on page 3. Capital C, ends with !',765,284,450,12,'#D9E4DC')
rows([('1','Sign in','Type your username and the password, then press Sign in. Five wrong tries lock the account for a minute, rising to 15 minutes: wait, then try again.'),
      ('2','Find your menu','The menu on the left is grouped: Procurement, Plant operations, Payables, Banking. Each page of this guide ends with the exact menu path (OPEN …).'),
      ('3','“Confirm it’s me”','Bills of GHS 50,000 or more, supplier advances and payment runs ask you to confirm it’s you: press Confirm it’s me, sign in again, then Approve.'),
      ('4','“Page not found”','You’re signed in with an account that has no pages there. Press your name at the bottom of the left menu, Sign out, and sign in with your job’s username.'),
      ('5','Every list','Search and filters sit above each list. Open a record to see its status, history, documents and the next button to press.')],y=338,h=62)
strip('Test site','This is the team test site: practise freely, nothing here is a real purchase. The live site will have its own address and personal passwords.')
end()

# 03 ------------------------------------------------------------------ roles
base(3,'WHO DOES WHAT','Your job, your sign-in, your pages','Sign in with the username for the job you are doing. Your pages in this guide are listed on the right.')
table(['JOB','USERNAME','WHERE YOU WORK','YOUR PAGES'],[
['Department requester','Your department’s sign-in, e.g. rawmaterials, opsupervisor','Procurement → Requisitions','2, 7'],
['General Manager','gm','Procurement → Requisitions, Purchase orders, Supplier deliveries','7, 9, 10, 18'],
['Procurement officer','procurement','Procurement: Requisitions, Quotes, Purchase orders, Supplier deliveries, Receiving','6–13'],
['Weighbridge and gate operator','weighbridge','Plant operations → Gate, Weighbridge, Manual entry','11, 13'],
['Warehouse and raw materials','warehouse, rawmaterials','Plant operations → Warehouse; Procurement → Supplier deliveries','12, 13'],
['Operations supervisor','opsupervisor','Procurement → Supplier deliveries (late, early or unbooked trucks)','10, 11, 18'],
['Finance officer','officer','Payables: Suppliers, Purchase invoices, Supplier bills, Payment runs; Banking','6, 14–17, 19–22'],
['Finance manager','manager','Finance → Approvals; Payables → Suppliers (tax details); Settings','6, 16–18, 20'],
['Executive','executive','Finance → Approvals (second signature on payment runs)','18, 20'],
],[230,300,452,210],rowh=52)
end()

# 04 ------------------------------------------------------------------ your day
base(4,'YOUR DAY AT A GLANCE','Where to start, what to check, when you’re done','Start on the page in the second column each morning and work down what is waiting for you.')
table(['JOB','START ON','CHECK EACH DAY','YOU’RE DONE WHEN'],[
['Requester','Procurement → Requisitions','Requisitions returned to you for changes','Yours show Approved, then Ordered'],
['General Manager','Procurement → Requisitions','Requisitions and orders waiting for you; truck exceptions','Nothing is waiting for your decision'],
['Procurement officer','Procurement dashboard','Approved requisitions to buy; quotes due; issued orders with no truck booked','Every issued order has its truck booked'],
['Weighbridge operator','Plant operations → Gate','Expected supplier deliveries today; trucks waiting for a weight','Every truck in has both weights or has left'],
['Warehouse','Plant operations → Warehouse','Receiving → To offload; store deliveries to count','Every loaded truck offloaded or refused; counts recorded'],
['Finance officer','Payables → Purchase invoices','To record and On hold; bills due to pay; Money out in Banking','Invoices recorded and bank lines matched'],
['Finance manager','Finance → Approvals','Bills, advances, credits and payment runs waiting','Nothing waiting; supplier tax details current'],
['Executive','Finance → Approvals','Payment runs waiting for the second signature','Nothing waiting'],
],[200,250,452,290],rowh=50)
strip('Not sure what comes next?','Open the record and read its status. This guide’s page for that stage says who acts next and which button they press.')
end()

# 05 ------------------------------------------------------------------ ownership map
base(5,'OWNERSHIP MAP','Who hands the work to whom','Follow the numbers. The job changes at each handoff; the purchase keeps the same order number all the way to the bank.')
lanes=['Requester','General Manager','Procurement','Gate, weighbridge, stores','Finance officer','Finance approvers']
for i,name in enumerate(lanes):
 yy=207+i*68;box(44,yy,1192,61,WHITE if i%2==0 else '#F0F1EB',None,8);para(name,58,yy+14,150,12,INK,True,maxh=36)
node=[(0,0,'1 · Requisition'),(1,1,'2 · GM approves'),(2,2,'3 · Quotes'),(3,2,'4 · Order + booking'),(4,3,'5 · Receive'),(5,4,'6 · Record invoice'),(6,5,'7 · Bills entered in Finance'),(7,4,'8 · Payment run'),(8,5,'9 · Two signatures'),(9,4,'10 · Paid + matched')]
positions=[]
for cl,r,name in node:
 xx=214+cl*101;yy=207+r*68+9;positions.append((xx+47,yy+21));box(xx,yy,95,44,MINT if r>=4 else PALE,None,8);para(name,xx+7,yy+6,81,10,INK,True,maxh=34)
for a,b in zip(positions,positions[1:]):arrow(a[0]+45,a[1],b[0]-45,b[1],GOLD)
strip('Two approval streams','The GM approves buying. The finance manager approves every supplier bill before it posts, wherever it was recorded, plus advances, credit notes and payment runs.')
end()

# 06 ------------------------------------------------------------------ suppliers
base(6,'BEFORE YOU BUY  /  SUPPLIERS','Set the supplier up once, completely','Procurement and Finance share one supplier list. An invoice can’t be recorded for a supplier with no TIN, and Finance needs bank or mobile money details to pay.')
card(44,212,382,380,'Finance officer','Add or update the supplier','<b>Payables → Suppliers → New supplier.</b> Enter the Name, what it Supplies, TIN, Phone, Email, Address, Terms (days) and the currency its Bills come in.<br/><br/>Add the Bank and Account number, or the Mobile money number, and the Default expense or stock account.')
card(449,212,382,380,'Finance manager','Set the tax details','Only the finance manager sets the <b>Withholding tax</b> type and residence.<br/><br/><b>Own rate (%)</b>: leave blank to use the type’s rate (goods 3%, services 7.5%, works 5%), or enter the supplier’s own rate, 0–30%.<br/><br/>For a GRA exemption enter the <b>Exemption certificate no.</b> and <b>Certificate expires</b>. Withholding restarts by itself after that date.',GREEN,MINT)
card(854,212,382,380,'Procurement','Check before you order','<b>Procurement → Suppliers</b> shows each supplier and its recent deliveries. New suppliers are added by Finance or the system administrator.<br/><br/>The checks at the top of a supplier’s record in Payables warn about a missing TIN or bank details, or an exemption about to expire. Ask Finance to fix them before the order goes out.',BLUE,ICE)
screen('/finance/payables/suppliers','Finance → Payables → Suppliers   •   Procurement → Suppliers')
strip('Why it matters','No TIN: the invoice is refused. No bank details: Finance has nowhere to send the money. Wrong tax type: the wrong withholding is taken. Fix the supplier first.')
end()

# 07 ------------------------------------------------------------------ requisition
base(7,'STAGE 01  /  REQUEST AND APPROVE','Requisition: say what the plant needs','The requisition is the department’s request to buy. The GM’s approval lets Procurement start buying.')
card(44,212,382,269,'Requester','Create the requisition','<b>Procurement → Requisitions → New requisition.</b> Choose the department and the items (the stock item where there is one), quantity, unit, estimated price, the date you need it and why. Attach any supporting document and send it.')
card(449,212,382,269,'General Manager','Decide','Open it from Requisitions. Check the need, quantity, cost and budget, then press <b>Approve</b>, <b>Return for changes</b> (say what to fix) or <b>Reject</b> (say why). Nobody can approve a requisition they raised.',GREEN,MINT)
card(854,212,382,269,'Procurement','Start buying','On an approved requisition press <b>Get quotes</b> to ask suppliers for prices, or <b>Order directly</b> where the rules allow a direct purchase (the reason is required).',BLUE,ICE)
box(44,505,1192,85,INK,INK)
para('SUBMITTED',65,530,180,16,WHITE,True);arrow(245,548,294,548,'#D0B579');para('APPROVED',311,530,180,16,WHITE,True);arrow(496,548,549,548,'#D0B579');para('ORDERED',568,530,180,16,WHITE,True);arrow(752,548,805,548,'#D0B579');para('DONE / DELIVERED',823,530,360,16,WHITE,True)
screen('/procurement/requisitions','Procurement → Requisitions')
strip('If it comes back to you','A returned requisition shows the GM’s note. Fix it and press Change and send again: it goes back to the GM. Approval is not an order yet.')
end()

# 08 ------------------------------------------------------------------ quotes
base(8,'STAGE 02  /  QUOTES','Get prices and choose the supplier','Procurement keeps every offer and the reason for the choice with the approved requisition.')
rows([('1','Open the request','On the approved requisition press Get quotes. Choose the suppliers to ask and the date replies are due, then press Open request.'),
      ('2','Add each quote','As each supplier replies press Add: the price, currency, how long the price holds and the delivery terms. Attach the supplier’s quotation.'),
      ('3','Compare','Check price and suitability side by side. If fewer quotes came in than required, or you choose a dearer offer, the system asks for the reason.'),
      ('4','Award','Choose the supplier and press Award and make the order. The supplier, items and prices go into the purchase order.'),
      ('5','Check the order','Before it is approved or issued, confirm quantities, delivery site, currency and dates (page 9).')],h=76)
screen('/procurement/quotes','Procurement → Quotes')
strip('Record what really happened','Enter only the quotes suppliers actually sent. Where the rules allow fewer, give the reason; never invent a quote to reach the count.')
end()

# 09 ------------------------------------------------------------------ purchase order
base(9,'STAGE 03  /  PURCHASE ORDER','Approved, issued, received: three different states','The purchase order tells the supplier what to send. Issuing it does not receive anything or create a bill.')
card(44,212,382,279,'Procurement','Check the order','Open <b>Procurement → Purchase orders</b>. Check the supplier, item, quantity, unit price, tax, currency and exchange rate, delivery site and due date. The receiving method (weighbridge, store or service) decides how the delivery is accepted.')
card(449,212,382,279,'General Manager','Approve when asked','When an order needs the GM, it waits with <b>Approve</b>. The GM presses Approve, or Reject with the reason. Approving the requisition does not approve the order: they are two decisions.',GREEN,MINT)
card(854,212,382,279,'Procurement','Issue it','Press <b>Issue order</b>, download the <b>Order PDF</b> and send it to the supplier. For goods that come by truck, book the truck next (page 10).',BLUE,ICE)
box(44,514,1192,77,MINT,MINT);para('APPROVED = may be issued     •     ISSUED = waiting for delivery     •     RECEIVED = everything ordered was accepted',65,535,1150,15,GREEN,True,maxh=45)
screen('/procurement/orders','Procurement → Purchase orders')
strip('Changing an order later','Close short ends an order when the rest won’t come; it needs a reason. Cancel order stops one that shouldn’t go ahead. Orders are never deleted.')
end()

# 10 ------------------------------------------------------------------ book the truck
base(10,'STAGE 04  /  BOOK THE TRUCK','Book the supplier’s truck before it arrives','Procurement books every supplier truck against an issued order line. The gate checks the booking; the weighbridge fills its details from it.')
card(44,212,382,351,'Procurement','Make the booking','Open the issued order and press <b>Book supplier delivery</b>, or use Supplier deliveries.<br/><br/>Choose the order line and the most this truck will bring. Enter the truck number, driver name and phone, and an arrival window of up to 24 hours.<br/><br/>Booked quantities are reserved, so an order can’t be overbooked.')
card(449,212,382,351,'Supplier and driver','Carry the reference','Download the <b>Appointment QR / PDF</b> and send it to the supplier.<br/><br/>It shows the order, supplier, item, quantity, truck, driver and time window. The driver shows it at the gate.<br/><br/>A cancelled booking, or a truck outside its window, is refused.',BLUE,ICE)
card(854,212,382,351,'Late, early or unbooked','Ask for an exception','Book the unplanned truck with the reason, or press <b>Request arrival exception</b> on a late or early booking.<br/><br/>The GM or operations supervisor approves it in Supplier deliveries; it can’t be the person who asked. The approval lasts 24 hours.',GREEN,MINT)
screen('/procurement/delivery-appointments','Procurement → Supplier deliveries   •   Purchase orders → Book supplier delivery')
strip('A booking’s life','SCHEDULED → ARRIVED (let in) → RECEIVED (weighed or counted) → COMPLETED (left). Cancel unused bookings to free their quantity; a changed truck is cancelled and booked again.')
end()

# 11 ------------------------------------------------------------------ gate
base(11,'STAGE 05  /  GATE','Let the right truck in on its booking','The weighbridge operator runs the gate. The gate checks the booking; it never creates a receipt, a bill or a payment.')
rows([('1','Find the booking','Plant operations → Gate. Scan the appointment QR, type its reference, or search the truck number. Expected supplier deliveries lists today’s bookings.'),
      ('2','Check truck and driver','Compare the plate and the driver with the booking. Confirm the supplier, order, material and quantity shown on screen.'),
      ('3','Check its timing','The booking must be scheduled and its order still open. Trucks are let in from 30 minutes before to 30 minutes after their window, unless an exception is approved.'),
      ('4','Let it in','Press Confirm truck and let in. The gate pass carries the booking and order. A cancelled, used, wrong-truck or out-of-window booking is refused.'),
      ('5','Before it leaves','A raw material truck needs both weights. A store delivery needs its receipt from Procurement. The gate then lets it out and the booking is completed.')],h=76)
screen('/operations/gate','Plant operations → Gate → Expected supplier deliveries')
strip('No booking at the gate?','Keep the truck waiting. Procurement books it with the reason and asks for an exception; the GM or operations supervisor approves before it comes in.')
end()

# 12 ------------------------------------------------------------------ receiving paths
base(12,'STAGE 06  /  THREE WAYS TO RECEIVE','How the delivery is accepted depends on what was bought','Every path records what was accepted. Only accepted quantities can be invoiced; refused ones never can.')
card(44,212,382,351,'A · Raw materials','Two weights make the receipt','Clinker, gypsum, limestone and other bulk loads. The truck is let in on its booking and weighed loaded, then empty (page 13).<br/><br/>Loaded minus empty gives the net tonnes. The receipt is made on the booked order line and valued at the order price straight away.',BLUE,ICE)
card(449,212,382,351,'B · Store deliveries','Count what the store accepted','<b>Procurement → Receiving → Mark as delivered.</b> Pick the Arrived supplier truck, the Date and the Delivery note no.<br/><br/>If anything was refused, tick Some items were not accepted and enter the quantity and Why.<br/><br/>Accepted stock goes into the store at the order price, and the truck may leave.',GOLD,WHITE)
card(854,212,382,351,'C · Services','Confirm the work was done','<b>Procurement → Receiving → Mark as delivered</b>, choosing Service / non-truck receipt — no appointment.<br/><br/>Attach the completion evidence. Finance then invoices the accepted service. No stock is created.',GREEN,MINT)
screen('/procurement/receiving','Procurement → Receiving')
strip('Part deliveries are fine','If 30 of 150 tonnes arrive, Finance can invoice those 30 tonnes. The other 120 stay on the order for later trucks, each with its own booking.')
end()

# 13 ------------------------------------------------------------------ weighbridge
base(13,'RAW MATERIALS  /  TRUCK TO RECEIPT','Two weights and an offload turn a truck visit into a receipt','Once the truck is in on its booking, the receipt is made by itself when the warehouse has confirmed the offload and both weights are in.')
rows([('1','Gate','The truck is let in on its booking (page 11). Its booking now travels with it.'),
      ('2','Loaded weight','Weigh it loaded on arrival (gross). The scale sends the weight; if the scale is down, use Manual entry: type the truck number and its supplier, material and driver fill in from the booking.'),
      ('3','Offload','Warehouse → Receiving → To offload: check the load against the waybill, then Mark as offloaded with the bay, or Refuse load with the reason. The exit bridge waits until then.'),
      ('4','Empty weight','Weigh it empty at the exit bridge (tare). Net = loaded − empty; tonnes = net kg ÷ 1,000. A refused load leaves loaded and nothing is received.'),
      ('5','Received and valued','Stock goes up and the receipt is made on the booked order line, valued at tonnes × order price. Finance sees it at once as received, not yet invoiced.'),
      ('6','Loads not on an order','A load weighed with no booking waits under Procurement → Receiving. Press Link a ticket to put it on the right order; it is valued then.')],h=65)
screen('/operations/weighbridge','Plant operations → Weighbridge, Manual entry   •   Warehouse → Receiving')
strip('What stops a receipt','No booking, a different truck, supplier or material, no offload confirmed, a missing weight, or more than is left on the order. The weights are kept so a supervisor can correct the match.')
end()

# 14 ------------------------------------------------------------------ to record
base(14,'FINANCE HANDOFF  /  PURCHASE INVOICES','Why an order may not be in “To record”','To record lists orders with accepted deliveries that have no invoice yet. It is not a list of every issued order.')
card(44,212,586,180,'Check 1','Was the order issued and the truck booked?','An issued order with nothing received has nothing to invoice. Ask Procurement whether the truck has come.')
card(650,212,586,180,'Check 2','Was anything accepted?','Raw materials need both weights; store deliveries need Mark as delivered; services need their confirmation (page 12).')
card(44,412,586,180,'Check 3','Is it already invoiced?','Look under Recorded: the invoice there shows its bill and payment status. A delivery can only be on one live invoice.')
card(650,412,586,180,'Check 4','Is the receipt on this order?','Check the booking, supplier, material and quantity. Refused or cancelled deliveries never appear; a receipt can’t be moved to another order.')
screen('/finance/payables/purchase-invoices','Finance → Payables → Purchase invoices → To record')
strip('The rule','An order stays in To record while it has accepted deliveries without an invoice. Once every delivery is invoiced it leaves the list; find it under Recorded.')
end()

# 15 ------------------------------------------------------------------ record the invoice
base(15,'STAGE 07  /  FINANCE OFFICER','Record the supplier’s invoice once','Finance uses the order’s supplier, prices, currency and exchange rate, and the deliveries that were accepted.')
rows([('1','Open the order','Payables → Purchase invoices → To record. Open the order and press Record invoice.'),
      ('2','Tick the deliveries','Under Deliveries this invoice covers, tick only the deliveries this invoice bills. One order can be invoiced in parts.'),
      ('3','Copy the invoice','Enter the Supplier’s invoice number, Invoice date, the printed total including tax and the Price on the invoice. Attach a scan or photo of the supplier’s invoice: it is required.'),
      ('4','Read “Does it match?”','The system compares prices, quantities and the total with the order and deliveries. Matched: press Record. Not matched: it is saved On hold with the reasons (page 16).'),
      ('5','Follow it through','The invoice makes one Finance bill. Open it from Recorded to see its status, tax, documents and the truck booking it came from.')],h=76)
screen('/finance/payables/purchase-invoices','Finance → Payables → Purchase invoices')
strip('Refused on purpose','An invoice number already used for this supplier, a delivery already invoiced, or a supplier with no TIN is refused. To replace an invoice, reject it first (page 16).')
end()

# 16 ------------------------------------------------------------------ the bill
base(16,'STAGE 08  /  THE BILL','Every bill waits for the finance manager','Matched or not, recorded in Procurement or in Finance, no bill posts until the finance manager approves it.')
card(44,212,382,324,'Matched in Procurement','Waits for the finance manager','Recording the invoice creates the bill as Pending approval; Procurement sees it is waiting for Finance approval.<br/><br/>The finance manager opens it in <b>Finance → Approvals</b> and presses Approve, which posts it and makes it ready to pay, or Reject with a note.',GREEN,MINT)
card(449,212,382,324,'Not matched','On hold until fixed','<b>Purchase invoices → On hold</b> shows Why it is on hold. Get a corrected invoice or a credit note, update it, then press <b>Check again</b>.<br/><br/>If the invoice is wrong, press <b>Reject</b> with a Reason: its deliveries are freed for the replacement invoice.',RED,BLUSH)
card(854,212,382,324,'Entered in Finance','Waits for the finance manager','A bill entered under <b>Supplier bills → Enter a bill</b> goes for approval with <b>Save and submit</b>.<br/><br/>The finance manager opens it in <b>Finance → Approvals</b> and presses Approve, or Reject with a note. From GHS 50,000, Confirm it’s me comes first.',BLUE,ICE)
box(44,553,1192,39,WHITE);para('Bill states: PENDING_APPROVAL → POSTED → PART_PAID → PAID   |   Exceptions: ON_HOLD, REJECTED, VOID',62,563,1150,12,INK,True,maxh=25)
screen('/finance/payables/bills','Finance → Payables → Supplier bills   •   Purchase invoices → On hold   •   Finance → Approvals')
strip('Replacing a rejected or void invoice','Open it under Purchase invoices → Recorded and press Release deliveries for replacement with a reason. The original stays on file; record the new one from To record.')
end()

# 17 ------------------------------------------------------------------ tax
base(17,'TAX  /  ON SUPPLIER BILLS','Choose the VAT code; withholding follows the supplier','VAT is chosen on each invoice line. Withholding comes from the supplier’s tax details and is taken when the supplier is paid.')
table(['VAT CODE','USE IT FOR'],[
['Standard rate (20%)','Normal purchases from a VAT-registered supplier.'],
['Zero-rated (0%)','Supplies the supplier’s invoice shows at 0%.'],
['Exempt','Exempt supplies. No input tax is claimed.'],
['Import relief (0%)','Imports under a GRA relief licence. Enter the GRA relief licence no. on the bill; it is required.'],
['Standard rate before 2026 (21.9%)','Only invoices dated before 1 January 2026.'],
],[250,330],x=44,y=205,rowh=62)
table(['WITHHOLDING','RATE TAKEN AT PAYMENT'],[
['Goods, resident supplier','3%'],
['Services, resident supplier','7.5%'],
['Works, resident supplier','5%'],
['Non-resident, services or works','20%'],
['Non-resident, imported goods','0%'],
['Supplier’s own rate','As set by the finance manager (0–30%)'],
['Valid GRA exemption','0% until the certificate expires'],
],[300,280],x=656,y=205,rowh=50)
strip('Two rules that save mistakes','Withholding is worked out at payment, not when the bill posts, as GRA requires. Import relief lines carry no input VAT; the VAT return lists them with their licence numbers.')
end()

# 18 ------------------------------------------------------------------ approvals
base(18,'APPROVALS  /  WHO SIGNS WHAT','Every decision, its approver and its extra check','Nobody approves their own request. Rejecting always needs a note. Finance approvals are in Finance → Approvals; the GM decides on the Procurement pages.')
table(['WHAT','WHO APPROVES','EXTRA CHECK'],[
['Requisition','General Manager','Approve, Return for changes, or Reject with the reason'],
['Purchase order, when it needs the GM','General Manager','Approval of the requisition does not cover the order'],
['Late, early or unbooked truck','GM or operations supervisor, not the person who asked','Lasts 24 hours'],
['Bill matched in Procurement','Finance manager','Approval posts it; Confirm it’s me from GHS 50,000'],
['Bill entered in Finance','Finance manager','Confirm it’s me from GHS 50,000'],
['Supplier advance','Finance manager','Confirm it’s me'],
['Supplier credit note','Finance manager','The bill stays out of payment runs until decided'],
['Payment run','Finance manager, then Executive','Two signatures; Confirm it’s me for each'],
['Supplier tax details','Finance manager only (edits them directly)','Exemption needs certificate number and expiry'],
],[330,400,462],rowh=52)
end()

# 19 ------------------------------------------------------------------ settlement check
base(19,'BEFORE THE RUN  /  CREDITS AND ADVANCES','Pay what is really owed','Before a bill goes into a payment run, Finance checks the supplier’s whole position.')
card(44,212,382,229,'Supplier credit','Reduce what is owed','Open the bill in <b>Supplier bills</b> and press <b>Record credit note</b>. The finance manager approves it; until then the bill stays out of new payment runs.',GREEN,MINT)
card(449,212,382,229,'Supplier advance','Use money already paid','Check for paid advances to the same supplier in the same currency. Press <b>Apply advance</b> on the bill before paying the rest.',BLUE,ICE)
card(854,212,382,229,'Withholding','Separate cash and tax','The run shows the supplier’s net cash and the withholding separately. The withholding is owed to GRA, not to the supplier.')
box(44,465,1192,126,INK,INK)
para('Left to pay = bill total − paid and applied − approved credits',70,486,1120,23,WHITE,True,maxh=40)
para('Cash to the supplier = amount being settled − withholding. The withholding stays as tax payable for the GRA return.',70,535,1110,14,'#D9E4DC',maxh=42)
screen('/finance/payables/advances','Finance → Payables → Advances and credits   •   Supplier bills → Apply advance')
strip('A new advance','Press Request advance, attach the supplier’s request, and the finance manager approves it. Once paid, apply it to the supplier’s bills as they arrive.')
end()

# 20 ------------------------------------------------------------------ payment run
base(20,'STAGE 09  /  PAYMENT RUN','Prepare the run, then collect both signatures','The finance manager signs first and the executive second. Only then can the payments be confirmed.')
card(44,212,382,307,'Finance officer','Prepare the run','<b>Payables → Payment runs → New payment run.</b> Choose the payment date and the posted bills to pay. Check net cash, withholding and any advance warning.<br/><br/>Press <b>Prepare run</b>, then <b>Submit for approval</b>.')
card(449,212,382,307,'Finance manager','First signature','Open the request in <b>Finance → Approvals</b>. Press <b>Confirm it’s me</b>, sign in again, then <b>Sign</b>. One signature leaves the run waiting for the executive.',GREEN,MINT)
card(854,212,382,307,'Executive','Second signature','Open the same request in Finance → Approvals, press <b>Confirm it’s me</b>, then <b>Approve</b>. The run becomes Approved and its bills can be marked paid.',BLUE,ICE)
box(44,542,1192,50,WHITE);para('DRAFT  →  AWAITING APPROVAL  →  APPROVED  →  PROCESSING  →  COMPLETED',66,557,1140,17,INK,True,maxh=28)
screen('/finance/payables/runs','Finance → Payables → Payment runs   •   Finance → Approvals')
strip('Wrong run?','A bill already in a live run, or waiting for a credit decision, can’t be picked. Cancel draft frees a wrong draft’s bills; a run awaiting approval is withdrawn from Approvals.')
end()

# 21 ------------------------------------------------------------------ mark paid
base(21,'STAGE 10  /  CONFIRM PAYMENT','Record the transfer that really happened','Mark paid after the bank or mobile money transfer has gone, using that transfer’s reference.')
card(44,212,586,221,'Finance officer','Mark each supplier paid','In the approved run, open each supplier and press <b>Mark paid</b>. Enter the bank or mobile money reference, attach the proof, then <b>Confirm payment</b>. Never type a made-up reference to clear a bill.')
card(650,212,586,221,'What the system does','Updates everything at once','The payment goes to the ledger with the withholding, the bill’s balance falls and the supplier’s statement updates. A foreign-currency payment uses that day’s rate and books the exchange difference.',GREEN,MINT)
box(44,458,1192,133,INK,INK);para('A run is Completed when every supplier in it is marked paid.',69,479,1130,23,WHITE,True,maxh=42);para('Procurement then sees the invoice as Paid. Matching the bank statement is still a separate step (page 22).',69,530,1110,15,'#D9E4DC',maxh=46)
screen('/finance/payables/runs','Finance → Payables → Payment runs → the approved run → Mark paid')
strip('Everything should tell the same story','Reference, supplier, currency, amount settled, withholding, cash sent, bill status and what is left to pay.')
end()

# 22 ------------------------------------------------------------------ bank
base(22,'STAGE 11  /  BANK MATCH AND CLOSE','Match the statement; never pay twice','Matching links a payment already recorded to its bank statement line. It never creates a second payment.')
rows([('1','Import the statement','Finance → Banking → Import statement. Choose the bank account and the CSV file from the bank, then press Import.'),
      ('2','Look at Money out','Open the Money out tab. Suggested lines already have a likely match: check date, amount and reference, then press Confirm (or Confirm strong matches).'),
      ('3','Match the rest','On an unmatched line press Match… and pick the paid bills or advances it covers. Account and currency must agree, and the amounts must add up to the line.'),
      ('4','Find differences','Bank charges, a wrong amount or a missing reference: find the cause first. Never match a line to a payment it doesn’t belong to.'),
      ('5','Check the reports','Outstanding supplier payments, supplier statements, payables tie-out, goods received not invoiced and the tax reports. Clear differences before month-end.')],h=76)
screen('/finance/banking','Finance → Banking   •   Reports')
strip('Four different “done”s','Order received = buying complete. Bill paid = supplier settled. Bank matched = statement agrees. Month-end close is Finance’s final check.')
end()

# 23 ------------------------------------------------------------------ troubleshooting
base(23,'WHEN SOMETHING DOESN’T MOVE','What you see, what it means, what to do','Start from the record’s status. Fix the cause through the normal step; the history is always kept.')
table(['WHAT YOU SEE','WHAT IT MEANS','WHAT TO DO'],[
['“Page not found” after signing in','Signed in with an account that has no pages there','Your name at the bottom of the menu → Sign out; sign in with your job’s username'],
['Truck refused at the gate','Booking, truck, driver, time window or order doesn’t match','Procurement fixes or rebooks it; late, early or unbooked needs an approved exception'],
['Manual entry: supplier and material empty','The truck has no booking','Check Supplier deliveries; Procurement books it, or choose the supplier and material yourself'],
['Weighed load not received','No booking, or supplier or material differs','A supervisor corrects the match, or Procurement presses Link a ticket'],
['Issued order not in To record','Nothing accepted yet, or already invoiced','Finish receiving (both weights for raw materials); look under Recorded'],
['Invoice refused','No TIN, number already used, or delivery already invoiced','Add the TIN in Payables → Suppliers; reject the old invoice to replace it'],
['Invoice On hold','Price, quantity or total differs from the order','Fix it and press Check again, or Reject so the replacement can be recorded'],
['“Enter the GRA import relief licence number”','An Import relief line without its licence','Type the licence in GRA relief licence no.'],
['Bill missing from New payment run','Not posted, already paid, in another run, or credit pending','Finish the approval or credit decision; cancel a wrong draft run'],
['Paid, but bank line unmatched','Paying and matching are separate steps','Import the statement and match it (page 22)'],
],[300,400,492],rowh=48)
end()

# 24 ------------------------------------------------------------------ glossary
base(24,'PLAIN-ENGLISH GLOSSARY','The words you will see','Say the plain meaning first; the short form follows.')
terms=[('REQ','Requisition','A department’s request to buy, with the need, quantity and estimate.'),('PO','Purchase order','The order sent to the supplier: what, how much and on which terms.'),('GRN','Goods received note','The record of what was received; invoices are matched to it.'),('GRNI','Goods received, not invoiced','What we owe for goods received before their invoice is recorded.'),('AP','Accounts payable','What the business owes suppliers, and pays.'),('WHT','Withholding tax','Tax kept back from a supplier payment and paid to GRA.'),('VAT','Value added tax','The invoice tax; input VAT is recorded apart from the cost.'),('FX','Foreign exchange','The rate used for a bill or payment in another currency.'),('PPV','Purchase price variance','The difference between the invoice price and the order price.'),('TIN','Taxpayer identification no.','The supplier’s GRA number; needed before an invoice is recorded.')]
for i,(tag,title,body) in enumerate(terms):
 r,k=divmod(i,2);xx=44+k*606;yy=208+r*85
 box(xx,yy,586,76,WHITE);para(tag,xx+17,yy+13,72,17,GOLD,True);para(title,xx+98,yy+10,466,12,INK,True,maxh=24);para(body,xx+98,yy+31,466,11,MUTED,maxh=36)
strip('Useful distinction','GRN is the receiving record. GRNI is the amount owed for it until the invoice arrives. Both carry the same order number.')
end()

# 25 ------------------------------------------------------------------ what changed, who to ask
base(25,'WHAT’S NEW  /  WHO TO ASK','Changes on 22 December, and where to get help','Read the left side if you used the system before today. Use the right side before you ask anyone.')
card(44,212,586,380,'New on 22 December 2026','What changed',
 '• Every supplier bill waits for the finance manager, including bills matched in Procurement; mismatches go On hold.<br/><br/>'
 '• Weighed loads are valued at the order price when received.<br/><br/>'
 '• Manual entry fills a booked truck’s details; the warehouse confirms each offload before the empty weight.<br/><br/>'
 '• The finance manager can set a supplier’s own withholding rate.<br/><br/>'
 '• New VAT code Import relief (0%), with the GRA licence number.<br/><br/>'
 '• Supplier trucks are booked before arrival and checked at the gate.<br/><br/>'
 '• Recording an invoice needs its scan and the supplier’s TIN.',GREEN,MINT)
card(650,212,586,380,'Who to ask','By topic, not by person',
 '<b>Can’t sign in, or the wrong menu:</b> system administrator.<br/><br/>'
 '<b>Supplier TIN, bank details:</b> finance officer.<br/><br/>'
 '<b>Withholding type, own rate, exemption:</b> finance manager.<br/><br/>'
 '<b>Requisitions, quotes, orders, bookings:</b> procurement officer.<br/><br/>'
 '<b>Truck at the gate or weighbridge:</b> weighbridge operator. Exceptions: operations supervisor.<br/><br/>'
 '<b>Bill approvals and payment runs:</b> finance manager.',BLUE,ICE)
box(44,611,1192,34,INK,INK,9);para('Done means: booking and gate visit linked  •  delivery accepted  •  invoice recorded  •  bill paid  •  statement matched  •  ledger agrees',62,620,1160,11,WHITE,True,maxh=22)
strip('Keep this guide open','Each page ends with the menu path (OPEN …); click it to go straight there. The first page shows the whole journey.',y=660)
end()

assert PAGE[0]==TOTAL,f'{PAGE[0]} pages drawn, TOTAL says {TOTAL}'
c.save();print(args.output)
