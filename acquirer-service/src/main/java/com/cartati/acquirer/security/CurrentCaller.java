package com.cartati.acquirer.security;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.cartati.acquirer.exception.UnauthenticatedException;
import com.cartati.commons.security.CartatiPrincipal;
import com.cartati.commons.security.CartatiRoles;

/**
 * Appelant de la requête, lu dans le JWT validé par cartati-commons (jamais dans un en-tête comme X-User-Id).
 * Les rôles d'entrée sont contrôlés par {@code @PreAuthorize} ; ici, les règles d'appartenance.
 */
@Component
public class CurrentCaller {

    public CartatiPrincipal require() {
        return CartatiPrincipal.current().orElseThrow(UnauthenticatedException::new);
    }

    public boolean isAdmin() {
        return require().hasRole(CartatiRoles.ADMIN);
    }

    /** Back-office de la banque (ADMIN ou AGENT) : consulte les paiements de tous les commerçants. */
    public boolean isBackOffice() {
        CartatiPrincipal principal = require();
        return principal.hasRole(CartatiRoles.ADMIN) || principal.hasRole(CartatiRoles.AGENT);
    }

    /** UUID de l'utilisateur ; null pour un jeton de service. */
    public UUID userIdOrNull() {
        return require().userId().orElse(null);
    }
}
