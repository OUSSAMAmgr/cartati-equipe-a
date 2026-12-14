package com.cartati.acquirer.service;

import java.time.Clock;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cartati.acquirer.domain.Merchant;
import com.cartati.acquirer.dto.MerchantRequest;
import com.cartati.acquirer.dto.MerchantResponse;
import com.cartati.acquirer.exception.ForbiddenOperationException;
import com.cartati.acquirer.exception.MerchantAlreadyExistsException;
import com.cartati.acquirer.exception.MerchantNotFoundException;
import com.cartati.acquirer.mapper.MerchantMapper;
import com.cartati.acquirer.repository.MerchantRepository;
import com.cartati.acquirer.security.CurrentCaller;

/**
 * Commerçants. L'administrateur les crée ; un utilisateur MERCHANT ne voit et n'utilise que le sien
 * (claim {@code sub} = {@code userId} du commerçant).
 */
@Service
@Transactional(readOnly = true)
public class MerchantService {

    private static final Logger log = LoggerFactory.getLogger(MerchantService.class);

    private final MerchantRepository repository;
    private final CurrentCaller caller;
    private final Clock clock;

    public MerchantService(MerchantRepository repository, CurrentCaller caller, Clock clock) {
        this.repository = repository;
        this.caller = caller;
        this.clock = clock;
    }

    @Transactional
    public MerchantResponse create(MerchantRequest request) {
        if (repository.existsByUserId(request.userId())) {
            throw new MerchantAlreadyExistsException();
        }
        Merchant merchant = Merchant.create(request.userId(), request.name(), request.country(),
                request.categoryCode(), caller.userIdOrNull(), clock.instant());
        try {
            repository.saveAndFlush(merchant);
        } catch (DataIntegrityViolationException e) {
            // Deux créations simultanées pour le même utilisateur : la contrainte unique tranche
            throw new MerchantAlreadyExistsException();
        }
        log.info("Commerçant {} créé pour l'utilisateur {}", merchant.getMerchantId(), merchant.getUserId());
        return MerchantMapper.toResponse(merchant);
    }

    /** Le commerçant de l'utilisateur connecté (404 COMMERCANT_INCONNU s'il n'en a pas). */
    public MerchantResponse findMine() {
        UUID userId = caller.userIdOrNull();
        if (userId == null) {
            throw new MerchantNotFoundException();
        }
        return repository.findByUserId(userId)
                .map(MerchantMapper::toResponse)
                .orElseThrow(MerchantNotFoundException::new);
    }

    /**
     * Le commerçant {@code merchantId}, à condition que l'appelant en soit l'utilisateur (ou le back-office,
     * ADMIN ou AGENT, si {@code backOfficeAllowed} : consultation seulement). Commerçant inconnu ou d'un autre :
     * 403, sans distinguer (pas d'énumération).
     */
    public Merchant requireAccessible(String merchantId, boolean backOfficeAllowed) {
        Merchant merchant = repository.findById(merchantId).orElse(null);
        if (backOfficeAllowed && caller.isBackOffice()) {
            if (merchant == null) {
                throw new MerchantNotFoundException();
            }
            return merchant;
        }
        if (merchant == null || !merchant.isOwnedBy(caller.userIdOrNull())) {
            throw new ForbiddenOperationException("Ce commerçant n'est pas le vôtre");
        }
        return merchant;
    }
}
