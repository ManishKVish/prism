package com.prism.gateway.core;

import com.prism.gateway.config.GatewayConfig;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Cost = tokens x price per 1M, from the provided price table, using the token
 * counts the provider reported. Client-declared tokens are never used.
 */
@Component
public class CostCalculator {

    private static final BigDecimal MILLION = new BigDecimal("1000000");
    private static final int SCALE = 12;

    public BigDecimal cost(GatewayConfig.ModelPrice price, int promptTokens, int completionTokens) {
        if (price == null) {
            return BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP);
        }
        BigDecimal input = BigDecimal.valueOf(Math.max(0, promptTokens)).multiply(price.inputPer1m());
        BigDecimal output = BigDecimal.valueOf(Math.max(0, completionTokens)).multiply(price.outputPer1m());
        return input.add(output).divide(MILLION, SCALE, RoundingMode.HALF_UP);
    }

    /** The known floor of a request's cost: we cannot know the completion yet. */
    public BigDecimal promptOnly(GatewayConfig.ModelPrice price, int promptTokens) {
        if (price == null) {
            return BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP);
        }
        return BigDecimal.valueOf(Math.max(0, promptTokens))
                .multiply(price.inputPer1m())
                .divide(MILLION, SCALE, RoundingMode.HALF_UP);
    }

    /** Header form: plain decimal, no exponent, trailing zeros removed. */
    public String header(BigDecimal cost) {
        return cost.stripTrailingZeros().toPlainString();
    }

    /** Coarse prompt token estimate used only for budget reservation before the call. */
    public int estimatePromptTokens(String text) {
        if (text == null || text.isBlank()) {
            return 1;
        }
        return Math.max(1, text.trim().split("\\s+").length);
    }
}
