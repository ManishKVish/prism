package com.prism.gateway.core;

import com.prism.gateway.config.GatewayConfig;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class CostCalculatorTest {

    private final CostCalculator calculator = new CostCalculator();
    private final GatewayConfig.ModelPrice alphaSmall =
            new GatewayConfig.ModelPrice(new BigDecimal("0.15"), new BigDecimal("0.60"));

    @Test
    void computesCostFromProviderTokensAndPriceTable() {
        // 1000 prompt tokens at $0.15/1M + 500 completion tokens at $0.60/1M
        BigDecimal cost = calculator.cost(alphaSmall, 1000, 500);
        assertThat(cost).isEqualByComparingTo(new BigDecimal("0.00045"));
    }

    @Test
    void formatsHeaderWithoutExponent() {
        assertThat(calculator.header(new BigDecimal("0.00045"))).isEqualTo("0.00045");
        assertThat(calculator.header(BigDecimal.ZERO)).isEqualTo("0");
    }

    @Test
    void unknownPriceCostsZero() {
        assertThat(calculator.cost(null, 100, 100)).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void promptOnlyIsTheKnownFloorOfTheCost() {
        assertThat(calculator.promptOnly(alphaSmall, 1000)).isEqualByComparingTo(new BigDecimal("0.00015"));
    }
}
