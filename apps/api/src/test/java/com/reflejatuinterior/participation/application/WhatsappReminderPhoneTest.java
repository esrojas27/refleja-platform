package com.reflejatuinterior.participation.application;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class WhatsappReminderPhoneTest {
    @ParameterizedTest @CsvSource({"3001234567,Colombia,573001234567","300 123 4567,colombia,573001234567",
        "+57 (300) 123-4567,Colombia,573001234567","573001234567,Colombia,573001234567",
        "+1 (415) 555-2671,Estados Unidos,14155552671","+34 612345678,España,34612345678"})
    void normalizesOnlyExplicitInternationalNumbersOrColombianMobileNumbers(String input,String country,String expected){
        var result=WhatsappReminderPhone.parse(input,country);assertThat(result.number()).isEqualTo(expected);assertThat(result.issue()).isNull();
    }
    @ParameterizedTest @NullAndEmptySource @ValueSource(strings={" ","3001234567ext2","javascript:alert(1)","+0000000000","+1","+1234567890123456"})
    void rejectsMissingMalformedOrOutOfRangeNumbers(String input){var result=WhatsappReminderPhone.parse(input,"Colombia");assertThat(result.number()).isNull();assertThat(result.issue()).isNotBlank();}
    @ParameterizedTest @ValueSource(strings={"Estados Unidos","España","","Canada"})
    void doesNotGuessColombiaForOtherCountries(String country){assertThat(WhatsappReminderPhone.parse("3001234567",country).number()).isNull();}
}
