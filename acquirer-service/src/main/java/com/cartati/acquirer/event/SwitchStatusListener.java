package com.cartati.acquirer.event;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import com.cartati.commons.kafka.CartatiTopics;
import com.cartati.commons.kafka.InvalidEventException;
import com.cartati.commons.web.TransactionContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Consommateur de {@code payment.status} : seuls les statuts du switch ({@code source: SWITCH}) concernent
 * l'acquéreur ; message illisible ou incomplet → DLT ; erreur transitoire (conflit de version) → reprise.
 */
@Component
public class SwitchStatusListener {

    private final SwitchStatusHandler handler;
    private final ObjectMapper json;

    public SwitchStatusListener(SwitchStatusHandler handler, ObjectMapper json) {
        this.handler = handler;
        this.json = json;
    }

    @KafkaListener(topics = CartatiTopics.PAYMENT_STATUS)
    public void onStatus(ConsumerRecord<String, String> record) {
        PaymentStatusChanged event;
        try {
            event = json.readValue(record.value(), PaymentStatusChanged.class);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new InvalidEventException("Statut illisible", e);
        }
        if (event == null || !event.hasRequiredFields()) {
            throw new InvalidEventException("Statut incomplet (champs obligatoires du contrat absents)");
        }
        if (event.source() != EventSource.SWITCH) {
            return;
        }
        try (TransactionContext.Scope ignored = TransactionContext.open(event.transactionId())) {
            handler.handle(event);
        } catch (IllegalArgumentException e) {
            // Décision incohérente (AUTORISEE sans code...) : la relire ne changera rien
            throw new InvalidEventException("Statut incohérent : " + e.getMessage(), e);
        }
    }
}
