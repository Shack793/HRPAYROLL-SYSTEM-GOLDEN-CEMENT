package com.pms.finance.fleet.internal;

import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.BarcodeFormat;
import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import java.util.*;
import java.io.ByteArrayOutputStream;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/operations/appointments")
@PreAuthorize("hasAnyAuthority('PERM_APPOINTMENTS_MANAGE','PERM_GATE_RECORD','PERM_WEIGHBRIDGE_RECORD','PERM_OPERATIONS_OVERSIGHT')")
@Transactional
public class AppointmentPasses {
    private final JdbcClient jdbc;
    private final Appointments appointments;
    private final DocumentsApi documents;
    private final FinanceProperties properties;
    private final FinanceClock clock;
    private final AuditService audit;
    public AppointmentPasses(JdbcClient jdbc, Appointments appointments, DocumentsApi documents, FinanceProperties properties, FinanceClock clock, AuditService audit) {
        this.jdbc=jdbc;this.appointments=appointments;this.documents=documents;this.properties=properties;this.clock=clock;this.audit=audit;
    }
    @GetMapping("/{id}/pass.pdf")
    public ResponseEntity<byte[]> pass(@PathVariable UUID id) {
        var a=appointments.get(id);
        var tokens=jdbc.sql("SELECT outbound_token,inbound_token,outbound_used_at,inbound_used_at FROM fleet.appointments WHERE id=:id").param("id",id).query().singleRow();
        Map<String,Object> model=new HashMap<>();model.put("title","Truck appointment");model.put("appointment",a);model.put("tokens",tokens);
        for(String dir:List.of("outbound","inbound")) model.put(dir+"Qr",qr(properties.publicBaseUrl()+"/operations/appointments?scan="+tokens.get(dir+"_token")));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header(HttpHeaders.CONTENT_DISPOSITION,"inline; filename=\"appointment.pdf\"")
                .header(HttpHeaders.CACHE_CONTROL,"no-store").body(documents.preview("appointment-pass",model,null));
    }
    @GetMapping("/scan")
    public Map<String,Object> check(@RequestParam String code) {return lookup(code,false);}
    @PostMapping("/scan")
    @PreAuthorize("hasAnyAuthority('PERM_APPOINTMENTS_MANAGE','PERM_GATE_RECORD')")
    public Map<String,Object> use(@RequestBody Map<String,String> in) {return lookup(in.get("code"),true);}
    private Map<String,Object> lookup(String code,boolean consume) {
        if(code==null || !code.matches("[a-f0-9]{32}")) throw new BusinessRuleException("BAD_PASS","Scan an appointment gate pass.");
        var row=jdbc.sql("SELECT id,status,outbound_token,outbound_used_at,inbound_used_at FROM fleet.appointments WHERE outbound_token=:code OR inbound_token=:code"+(consume?" FOR UPDATE":""))
                .param("code",code).query(new org.springframework.jdbc.core.ColumnMapRowMapper()).optional().orElseThrow(()->new NotFoundException("Appointment pass"));
        boolean out=code.equals(row.get("outbound_token"));
        String direction=out?"OUT":"IN";
        // A booking for several loads goes out again between loads, on the same pass.
        boolean valid=row.get(out?"outbound_used_at":"inbound_used_at")==null && (out?"SCHEDULED".equals(row.get("status"))||"BETWEEN_TRIPS".equals(row.get("status")):"DEPARTED".equals(row.get("status")));
        if(consume) {
            if(!valid) throw new BusinessRuleException("PASS_USED","This appointment pass is used, cancelled, or not valid for this direction yet.");
            jdbc.sql("UPDATE fleet.appointments SET "+(out?"outbound_used_at":"inbound_used_at")+"=:at WHERE id=:id").param("at",clock.now()).param("id",row.get("id")).update();
            audit.record("fleet.appointment_pass_used","appointment",row.get("id"),null,Map.of("direction",direction));
        }
        Map<String,Object> result=new LinkedHashMap<>();result.put("appointment",appointments.get((UUID)row.get("id")));result.put("direction",direction);
        result.put("valid",valid&&!consume);result.put("message",consume?"Pass consumed. Complete the gate and weighing checks for this truck.":valid?"Unused pass. Verify the truck and driver before recording this scan.":"Pass is used, cancelled, or not valid for this direction yet.");
        return result;
    }
    private static String qr(String value) {
        try {
            var bits=new QRCodeWriter().encode(value,BarcodeFormat.QR_CODE,240,240);
            var image=new BufferedImage(240,240,BufferedImage.TYPE_INT_RGB);
            for(int y=0;y<240;y++)for(int x=0;x<240;x++)image.setRGB(x,y,bits.get(x,y)?0:0xffffff);
            var bytes=new ByteArrayOutputStream();ImageIO.write(image,"png",bytes);
            return "data:image/png;base64,"+Base64.getEncoder().encodeToString(bytes.toByteArray());
        } catch(Exception e) {throw new IllegalStateException("Could not render appointment QR",e);}
    }
}
