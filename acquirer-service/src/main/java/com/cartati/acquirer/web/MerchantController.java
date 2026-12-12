package com.cartati.acquirer.web;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.cartati.acquirer.dto.MerchantRequest;
import com.cartati.acquirer.dto.MerchantResponse;
import com.cartati.acquirer.service.MerchantService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Contrôleur mince : rôle d'entrée (@PreAuthorize), validation du DTO, le reste dans le service. */
@RestController
@RequestMapping("/api/acquirer/merchants")
@Tag(name = "merchants")
public class MerchantController {

    private final MerchantService merchantService;

    public MerchantController(MerchantService merchantService) {
        this.merchantService = merchantService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Créer un commerçant lié à un utilisateur MERCHANT")
    public MerchantResponse create(@Valid @RequestBody MerchantRequest request) {
        return merchantService.create(request);
    }

    @GetMapping("/me")
    @PreAuthorize("hasRole('MERCHANT')")
    @Operation(summary = "Commerçant de l'utilisateur connecté")
    public MerchantResponse me() {
        return merchantService.findMine();
    }
}
