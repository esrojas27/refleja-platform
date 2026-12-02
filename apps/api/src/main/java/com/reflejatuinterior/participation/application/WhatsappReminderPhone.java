package com.reflejatuinterior.participation.application;

import java.text.Normalizer;
import java.util.Locale;

public final class WhatsappReminderPhone {
    private WhatsappReminderPhone() {}
    public record Contact(String number,String issue) {}
    public static Contact parse(String raw,String country) {
        if(raw==null||raw.isBlank()) return new Contact(null,"No tiene teléfono registrado.");
        var input=raw.strip();
        if(!input.matches("\\+?[0-9 ()-]+")) return new Contact(null,"El teléfono no tiene un formato válido.");
        var digits=input.replaceAll("[^0-9]","");
        var normalizedCountry=country==null?"":Normalizer.normalize(country,Normalizer.Form.NFD).replaceAll("\\p{M}","").strip().toLowerCase(Locale.ROOT);
        if(!input.startsWith("+") && digits.matches("3[0-9]{9}") && java.util.Set.of("colombia","co","col").contains(normalizedCountry))
            return new Contact("57"+digits,null);
        if(!input.startsWith("+") && digits.matches("573[0-9]{9}")) return new Contact(digits,null);
        if(input.startsWith("+")&&digits.matches("[1-9][0-9]{6,14}")) return new Contact(digits,null);
        return new Contact(null,"Revisa el teléfono e incluye el indicativo del país (por ejemplo, +57).");
    }
}
