package com.pms.finance.procurement.internal;

import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.operations.SupplierDeliveryApi.SupplierDeliveryArrival;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.http.*;

@RestController
@RequestMapping("/api/v1/procurement/delivery-appointments")
@PreAuthorize("isAuthenticated()")
class DeliveryAppointmentController {
    private final DeliveryAppointments appointments;
    private final DocumentsApi documents;
    DeliveryAppointmentController(DeliveryAppointments appointments,DocumentsApi documents) {this.appointments=appointments;this.documents=documents;}
    @io.swagger.v3.oas.annotations.Operation(operationId="supplierDeliveryAppointments",summary="Supplier arrivals against issued purchase orders")
    @GetMapping List<SupplierDeliveryArrival> list(@RequestParam(required=false) UUID orderId,@RequestParam(required=false) String q) {return appointments.list(orderId,q);}
    @io.swagger.v3.oas.annotations.Operation(operationId="supplierDeliveryAppointment")
    @GetMapping("/{id}") SupplierDeliveryArrival get(@PathVariable UUID id) {return appointments.get(id);}
    @io.swagger.v3.oas.annotations.Operation(operationId="bookSupplierDelivery")
    @PostMapping @ResponseStatus(HttpStatus.CREATED) SupplierDeliveryArrival book(@RequestBody DeliveryAppointments.SupplierDeliveryBooking in) {return appointments.create(in);}
    @io.swagger.v3.oas.annotations.Operation(operationId="cancelSupplierDelivery")
    @PostMapping("/{id}/cancel") SupplierDeliveryArrival cancel(@PathVariable UUID id,@RequestBody Map<String,String> in) {return appointments.cancel(id,in.get("reason"));}
    @io.swagger.v3.oas.annotations.Operation(operationId="requestSupplierArrivalException")
    @PostMapping("/{id}/request-exception") SupplierDeliveryArrival requestException(@PathVariable UUID id,@RequestBody Map<String,String> in) {return appointments.requestException(id,in.get("reason"));}
    @io.swagger.v3.oas.annotations.Operation(operationId="approveSupplierArrivalException")
    @PostMapping("/{id}/approve-exception") SupplierDeliveryArrival approveException(@PathVariable UUID id) {return appointments.approveException(id);}
    @io.swagger.v3.oas.annotations.Operation(operationId="supplierDeliveryAppointmentPass")
    @GetMapping("/{id}/pass.pdf") ResponseEntity<byte[]> pass(@PathVariable UUID id) throws Exception {
        var a=appointments.get(id);
        var bits=new com.google.zxing.qrcode.QRCodeWriter().encode(a.appointmentNo(),com.google.zxing.BarcodeFormat.QR_CODE,240,240);
        var image=new java.awt.image.BufferedImage(240,240,java.awt.image.BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<240;y++)for(int x=0;x<240;x++)image.setRGB(x,y,bits.get(x,y)?0:0xffffff);
        var bytes=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(image,"png",bytes);
        String qr="data:image/png;base64,"+java.util.Base64.getEncoder().encodeToString(bytes.toByteArray());
        byte[] pdf=documents.preview("supplier-delivery-pass",Map.of("title","Supplier delivery appointment","appointment",a,"qr",qr),null);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header(HttpHeaders.CACHE_CONTROL,"no-store")
                .header(HttpHeaders.CONTENT_DISPOSITION,"inline; filename=\""+a.appointmentNo()+".pdf\"").body(pdf);
    }
}
