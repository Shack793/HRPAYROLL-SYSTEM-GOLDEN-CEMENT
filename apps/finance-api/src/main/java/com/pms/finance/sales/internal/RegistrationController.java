package com.pms.finance.sales.internal;

import com.pms.finance.sales.internal.Registrations.SignUp;
import com.pms.finance.sales.internal.Registrations.Upload;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** The public sign-up for new distributors. No sign-in: the e-mailed link proves the address. */
@Tag(name = "Distributor registration", description = "Public sign-up for new distributors, confirmed by an e-mailed link")
@RestController
@RequestMapping("/api/v1/public/registrations")
class RegistrationController {

    static final String RECEIVED = "If the details are complete, we have emailed a link to confirm your registration. It works for 24 hours.";

    private final Registrations registrations;

    RegistrationController(Registrations registrations) {
        this.registrations = registrations;
    }

    @Operation(summary = "Register a new customer (reseller, contractor, institution or factory) with its documents: the business registration, or an institution's authority letter, and the contact's Ghana Card (up to three files each); a confirmation link is emailed")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, Object> register(@ModelAttribute SignUp in,
                                 @RequestPart(name = "registration", required = false) List<MultipartFile> registration,
                                 @RequestPart(name = "ghanaCard", required = false) List<MultipartFile> ghanaCard,
                                 @RequestPart(name = "tinCertificate", required = false) List<MultipartFile> tinCertificate,
                                 @RequestPart(name = "authorityLetter", required = false) List<MultipartFile> authorityLetter,
                                 HttpServletRequest request) throws IOException {
        List<Upload> files = new ArrayList<>();
        files.addAll(uploads("REGISTRATION", registration));
        files.addAll(uploads("GHANA_CARD", ghanaCard));
        files.addAll(uploads("TIN", tinCertificate));
        files.addAll(uploads("AUTHORITY_LETTER", authorityLetter));
        registrations.register(in, files, request.getRemoteAddr());
        return Map.of("status", "CHECK_EMAIL", "message", RECEIVED);
    }

    @Operation(summary = "Confirm a registration with the token from the emailed link; it goes to the sales manager")
    @PostMapping("/confirm")
    Map<String, Object> confirm(@RequestBody Confirmation in) {
        return registrations.confirm(in == null ? null : in.token());
    }

    @ExceptionHandler(Registrations.TooMany.class)
    ResponseEntity<ProblemDetail> tooMany(Registrations.TooMany e) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, e.getMessage());
        p.setTitle("Too many requests");
        p.setProperty("code", "RATE_LIMITED");
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "3600").body(p);
    }

    private static List<Upload> uploads(String kind, List<MultipartFile> files) throws IOException {
        List<Upload> out = new ArrayList<>();
        for (MultipartFile file : files == null ? List.<MultipartFile>of() : files) {
            if (file != null && !file.isEmpty()) {
                out.add(new Upload(kind, file.getOriginalFilename(), file.getContentType(), file.getBytes()));
            }
        }
        return out;
    }

    record Confirmation(String token) {
    }
}
