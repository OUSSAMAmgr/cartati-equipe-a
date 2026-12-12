package com.cartati.acquirer.dto;

import jakarta.validation.constraints.Positive;

/** Corps facultatif de {@code POST /payments/{id}/capture} : montant en centimes, la totalité par défaut. */
public record CaptureRequest(@Positive Long amount) {
}
