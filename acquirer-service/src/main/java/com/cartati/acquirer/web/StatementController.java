package com.cartati.acquirer.web;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cartati.acquirer.service.StatementService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Relevé journalier (JSON, ou CSV avec {@code Accept: text/csv}). */
@RestController
@RequestMapping("/api/acquirer/statements")
@Tag(name = "statements")
public class StatementController {

    static final MediaType TEXT_CSV = new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8);

    private final StatementService statements;

    public StatementController(StatementService statements) {
        this.statements = statements;
    }

    @GetMapping(value = "/daily", produces = {MediaType.APPLICATION_JSON_VALUE, "text/csv"})
    @PreAuthorize("hasAnyRole('MERCHANT', 'ADMIN')")
    @Operation(summary = "Relevé journalier : totaux par statut d'une journée UTC (Accept: text/csv pour l'export)")
    public ResponseEntity<?> daily(@RequestParam(required = false) String date,
                                   @RequestParam(required = false) String merchantId,
                                   @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept) {
        StatementService.Period period = statements.period(date, merchantId);
        if (wantsCsv(accept)) {
            return ResponseEntity.ok().contentType(TEXT_CSV)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"releve-" + period.merchantId()
                            + "-" + period.date() + ".csv\"")
                    .body(statements.csv(period));
        }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(statements.daily(period));
    }

    /** CSV seulement s'il est demandé explicitement (sinon JSON, y compris pour Accept absent ou *&#47;*). */
    private static boolean wantsCsv(String accept) {
        return accept != null && accept.contains("text/csv") && !accept.contains(MediaType.APPLICATION_JSON_VALUE);
    }
}
