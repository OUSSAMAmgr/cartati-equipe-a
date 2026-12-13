package com.cartati.acquirer.dto;

import java.util.List;

import org.springframework.data.domain.Page;

/** Page de paiements (contrat : PaymentPage). */
public record PaymentPageResponse(List<PaymentResponse> content, int page, int size, long totalElements,
                                  int totalPages) {

    public static PaymentPageResponse of(Page<PaymentResponse> page) {
        return new PaymentPageResponse(page.getContent(), page.getNumber(), page.getSize(), page.getTotalElements(),
                page.getTotalPages());
    }
}
