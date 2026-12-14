package com.cartati.acquirer.mapper;

import com.cartati.acquirer.domain.Merchant;
import com.cartati.acquirer.dto.MerchantResponse;

public final class MerchantMapper {

    private MerchantMapper() {
    }

    public static MerchantResponse toResponse(Merchant merchant) {
        return new MerchantResponse(merchant.getMerchantId(), merchant.getUserId(), merchant.getName(),
                merchant.getCountry(), merchant.getCategoryCode(), merchant.getPublishableKey(), merchant.getCreatedAt());
    }
}
