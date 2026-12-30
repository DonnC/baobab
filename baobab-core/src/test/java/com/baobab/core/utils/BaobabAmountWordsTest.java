package com.baobab.core.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class BaobabAmountWordsTest {

    private static BigDecimal n(String value) {
        return new BigDecimal(value);
    }

    @Test
    void wholeNumbers() {
        assertThat(BaobabAmountWords.whole(n("0"))).isEqualTo("Zero");
        assertThat(BaobabAmountWords.whole(n("7"))).isEqualTo("Seven");
        assertThat(BaobabAmountWords.whole(n("42"))).isEqualTo("Forty-two");
        assertThat(BaobabAmountWords.whole(n("307"))).isEqualTo("Three hundred and seven");
        assertThat(BaobabAmountWords.whole(n("1005"))).isEqualTo("One thousand and five");
        assertThat(BaobabAmountWords.whole(n("1234"))).isEqualTo("One thousand two hundred and thirty-four");
        assertThat(BaobabAmountWords.whole(n("2300000"))).isEqualTo("Two million three hundred thousand");
        assertThat(BaobabAmountWords.whole(n("1000001"))).isEqualTo("One million and one");
        assertThat(BaobabAmountWords.whole(n("-15.9"))).isEqualTo("Minus fifteen");
    }

    @Test
    void numbersWithAFraction() {
        assertThat(BaobabAmountWords.words(n("12.05"))).isEqualTo("Twelve point zero five");
        assertThat(BaobabAmountWords.words(n("3.50"))).isEqualTo("Three point five");
    }

    @Test
    void amountsWithACurrency() {
        assertThat(BaobabAmountWords.amount(n("1234.50"), "USD"))
                .isEqualTo("One thousand two hundred and thirty-four US dollars and fifty cents");
        assertThat(BaobabAmountWords.amount(n("1"), "usd")).isEqualTo("One US dollar");
        assertThat(BaobabAmountWords.amount(n("0.01"), "USD")).isEqualTo("One cent");
        assertThat(BaobabAmountWords.amount(n("0"), "ZWG")).isEqualTo("Zero ZiG");
        assertThat(BaobabAmountWords.amount(n("80.999"), "rand", "cents")).isEqualTo("Eighty-one rand");
        assertThat(BaobabAmountWords.amount(n("2.01"), "GBP")).isEqualTo("Two pounds and one penny");
        assertThat(BaobabAmountWords.amount(n("-5.25"), "EUR")).isEqualTo("Minus five euros and twenty-five cents");
        assertThat(BaobabAmountWords.amount(n("12"), "shillings")).isEqualTo("Twelve shillings");
    }

    @Test
    void refusesWhatItCannotWrite() {
        assertThatThrownBy(() -> BaobabAmountWords.amount(null, "USD")).hasMessageContaining("no amount");
        assertThatThrownBy(() -> BaobabAmountWords.whole(n("1000000000000000"))).hasMessageContaining("999 trillion");
    }
}
