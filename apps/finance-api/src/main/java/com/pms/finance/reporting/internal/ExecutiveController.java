package com.pms.finance.reporting.internal;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.pms.finance.platform.FinanceClock;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/executive")
@PreAuthorize("hasAuthority('PERM_EXECUTIVE_COCKPIT')")
public class ExecutiveController {
    private final ExecutiveService service; private final FinanceClock clock;
    public ExecutiveController(ExecutiveService service,FinanceClock clock){this.service=service;this.clock=clock;}
    @GetMapping
    public Map<String,Object> snapshot(@RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,
      @RequestParam(defaultValue="0") int delayDays,@RequestParam(defaultValue="100") int collectionPercent) {
        return service.snapshot(from==null?clock.today().withDayOfMonth(1):from,to==null?clock.today():to,delayDays,collectionPercent);
    }
    @GetMapping("/evidence")
    public Map<String,Object> evidence(@RequestParam String kind,@RequestParam(required=false) UUID customerId,@RequestParam(required=false) UUID sourceId,@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to) {
        return Map.of("kind",kind,"from",from,"to",to,"asAt",clock.now(),"rows",service.evidence(kind,from,to,customerId,sourceId),"limit",100);
    }
    record Review(String key,LocalDate dueDate,String nextAction,String status){}
    @PostMapping("/exceptions/ownership") @PreAuthorize("hasAuthority('PERM_EXECUTIVE_MANAGE')")
    public Map<String,Object> own(@RequestBody Review r){service.takeOwnership(r.key(),r.dueDate(),r.nextAction(),r.status());return Map.of("saved",true);}
    record Question(String question,LocalDate from,LocalDate to,int delayDays,int collectionPercent){}
    @PostMapping("/ask")
    public Map<String,Object> ask(@RequestBody Question q){return service.ask(q.question(),q.from(),q.to(),q.delayDays(),q.collectionPercent());}
    @GetMapping("/board-pack.pdf")
    public ResponseEntity<byte[]> boardPack(@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,
      @RequestParam(defaultValue="0") int delayDays,@RequestParam(defaultValue="100") int collectionPercent) throws Exception {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header(HttpHeaders.CACHE_CONTROL,"no-store")
          .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename("Golden-Cement-Ghana-Board-Pack-"+to+".pdf").build().toString())
          .body(pdf(service.snapshot(from,to,delayDays,collectionPercent)));
    }
    /** The Golden Cement eagle, faintly behind every page, as on every company document (scripts/brand/build-watermark.mjs). */
    private static final String WATERMARK = watermark();

    private static String watermark() {
        try (var in = new org.springframework.core.io.ClassPathResource("brand/golden-cement-watermark.jpg").getInputStream()) {
            return "data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(in.readAllBytes());
        } catch (java.io.IOException e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    static byte[] pdf(Map<String,Object> s) throws Exception {
        var p=(Map<String,Object>)s.get("period");var b=(Map<String,Object>)s.get("balances");var f=(Map<String,Object>)s.get("forecast");
        StringBuilder h=new StringBuilder("<html><head><style>@page{size:A4;margin:20mm 16mm;@bottom-right{content:'"+String.valueOf(s.get("company")).replaceAll("['\\\\]","")+" | Page ' counter(page);font-size:9px;color:#718075}}body{font-family:serif;color:#193b2b;font-size:10px;line-height:1.5}h1{font-size:32px;color:#b08a39;font-style:italic;margin:0}h2{font-size:19px;margin-top:26px;border-bottom:1px solid #d7dfd6;padding-bottom:7px}.masthead{background:#123427;color:#f4f0db;padding:24px}.muted{color:#657766}table{width:100%;border-collapse:collapse;margin:12px 0;table-layout:fixed}th{background:#edf3ed;text-align:left;font-size:9px}td,th{padding:7px;border-bottom:1px solid #e3e9e2;word-wrap:break-word}tr{page-break-inside:avoid}.note{background:#f5f4e9;padding:12px}.break{page-break-before:always}.wm{position:fixed;top:55mm;left:30mm;width:118mm;z-index:-1}</style></head><body>"+(WATERMARK==null?"":"<img class='wm' alt='' src='"+WATERMARK+"'/>")+"<div class='masthead'><h1>"+esc(s.get("company"))+"</h1><p>CHAIRMAN'S BOARD PACK</p><p>");
        h.append(esc(s.get("from"))).append(" to ").append(esc(s.get("to"))).append(" | GHS</p></div><p class='muted'>Generated ").append(esc(s.get("asAt"))).append(" | Africa/Accra</p><h2>Business position</h2>");
        List<Map<String,Object>> metrics=new ArrayList<>();
        for(String key:List.of("revenue","collected","invoiced","cogs","tonnes"))metrics.add(Map.of("measure",key,"value",p.get(key)));
        for(String key:List.of("cash","receivables","overdue","unbilled","payables"))metrics.add(Map.of("measure",key+" (current)","value",b.get(key)));
        table(h,metrics,List.of("measure","value"));
        h.append("<p class='note'>Gross contribution is revenue less recorded cost of sales. ").append(esc(p.get("missing_costs"))).append(" invoices have incomplete production costs; margins are provisional where costs are incomplete. Cash, receivables and exposure are current balances, not historical period-end balances.</p>");
        var target=(Map<String,Object>)s.get("target");
        if(target!=null&&Boolean.TRUE.equals(s.get("targetApplies")))h.append("<p>Approved full-month revenue target: GHS ").append(esc(target.get("sales"))).append(" | ").append(esc(target.get("name"))).append(". No daily proration.</p>");
        h.append("<h2>Chairman's briefing</h2>");
        for(var item:(List<Map<String,Object>>)s.get("briefing"))h.append("<p><strong>").append(esc(item.get("label"))).append("</strong><br/>").append(esc(item.get("text"))).append("</p>");
        h.append("<h2>Dispatch to cash</h2>");
        table(h,List.of(p),List.of("tonnes","invoiced","collected","reconciled"));
        h.append("<p class='muted'>Independent period totals; receipts and bank deposits may relate to earlier invoices. These are not a matched delivery cohort.</p><h2 class='break'>13-week cash outlook</h2><p>Collection assumption: ").append(esc(f.get("collectionPercent"))).append("%; additional delay: ").append(esc(f.get("delayDays"))).append(" days.</p><p class='note'>").append(esc(f.get("basis"))).append("</p>");
        table(h,(List<Map<String,Object>>)f.get("weeks"),List.of("start","inflow","outflow","closing"));
        h.append("<h2>Customer exposure and contribution</h2><p class='muted'>Top 20 of up to 100 customers ranked by current exposure. Revenue and cost cover the selected period.</p>");
        table(h,((List<Map<String,Object>>)s.get("customers")).stream().limit(20).toList(),List.of("name","revenue","cogs","exposure","missing_costs"));
        h.append("<h2>Priority exceptions</h2><p class='muted'>First 25 active review items. Acknowledgement does not alter financial records.</p>");
        table(h,((List<Map<String,Object>>)s.get("exceptions")).stream().limit(25).toList(),List.of("category","reference","amount","owner_name","due_date","next_action"));
        h.append("</body></html>");
        try(var bytes=new ByteArrayOutputStream()){var builder=new PdfRendererBuilder();builder.useFastMode();builder.withHtmlContent(h.toString(),null);builder.toStream(bytes);builder.run();return bytes.toByteArray();}
    }
    private static void table(StringBuilder h,List<Map<String,Object>> rows,List<String> keys){h.append("<table><tr>");for(String k:keys)h.append("<th>").append(esc(k.replace('_',' '))).append("</th>");h.append("</tr>");for(var r:rows){h.append("<tr>");for(String k:keys)h.append("<td>").append(esc(r.get(k))).append("</td>");h.append("</tr>");}h.append("</table>");}
    private static String esc(Object v){return v==null?"—":(v instanceof java.math.BigDecimal d?ExecutiveService.moneyText(d):v.toString()).replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;");}
}
