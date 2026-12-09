package com.nexus.dues;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class DuesAmountsTest {

    @Test
    void parsesPlainDecimalsToScaleTwo() {
        assertThat(DuesAmounts.parse("libraryDue", "100")).isEqualTo(new BigDecimal("100.00"));
        assertThat(DuesAmounts.parse("libraryDue", " 0.5 ")).isEqualTo(new BigDecimal("0.50"));
        assertThat(DuesAmounts.parse("libraryDue", "1.230")).isEqualTo(new BigDecimal("1.23"));
        assertThat(DuesAmounts.parse("libraryDue", ".75")).isEqualTo(new BigDecimal("0.75"));
        assertThat(DuesAmounts.parse("libraryDue", "10000000")).isEqualTo(new BigDecimal("10000000.00"));
    }

    @Test
    void rejectsGuessesAndOutOfRangeValues() {
        assertInvalid("", "libraryDue is required");
        assertInvalid("-1", "libraryDue must not be negative");
        assertInvalid("1.005", "libraryDue must have at most 2 decimal places");
        assertInvalid("10000000.01", "libraryDue must not exceed 10000000.00");
        for (String guess : new String[] {"1e3", "1,000", "Rs 10", "₹10", "NaN", "ten", "0x10"}) {
            assertInvalid(guess, "libraryDue is not a valid amount");
        }
    }

    @Test
    void duesStatusFollowsTheAmounts() {
        Dues dues = new Dues("0123456789abcdef01234567", BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        assertThat(dues.getStatus()).isEqualTo(DuesStatus.CLEARED);
        dues.setAmounts(new BigDecimal("10.00"), BigDecimal.ZERO, new BigDecimal("5.00"));
        assertThat(dues.getStatus()).isEqualTo(DuesStatus.PENDING);
        assertThat(dues.deduct(new BigDecimal("10.00"), BigDecimal.ZERO, new BigDecimal("5.00"))).isFalse();
        assertThat(dues.getStatus()).isEqualTo(DuesStatus.CLEARED);
        dues.setAmounts(new BigDecimal("3.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        assertThat(dues.deduct(new BigDecimal("4.00"), BigDecimal.ZERO, BigDecimal.ZERO)).isTrue();
        assertThat(dues.getLibraryDue()).isEqualByComparingTo("0");
    }

    private static void assertInvalid(String raw, String message) {
        assertThatThrownBy(() -> DuesAmounts.parse("libraryDue", raw))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(message);
    }
}
