// Strips control characters and unpaired surrogates from every JSON string, request parameter and path variable.
package com.pms.finance.platform.web;

import java.beans.PropertyEditorSupport;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.InitBinder;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.jdk.StringDeserializer;
import tools.jackson.databind.module.SimpleModule;

public final class InputSanitizing {

    private InputSanitizing() {
    }

    public static String strip(String value) {
        if (value == null) {
            return null;
        }
        StringBuilder out = null;
        int n = value.length();
        for (int i = 0; i < n; i++) {
            char c = value.charAt(i);
            boolean drop = (c < 0x20 && c != '\t' && c != '\n' && c != '\r') || c == 0x7F;
            if (Character.isHighSurrogate(c)) {
                if (i + 1 < n && Character.isLowSurrogate(value.charAt(i + 1))) {
                    if (out != null) {
                        out.append(c).append(value.charAt(i + 1));
                    }
                    i++;
                    continue;
                }
                drop = true;
            } else if (Character.isLowSurrogate(c)) {
                drop = true;
            }
            if (drop && out == null) {
                out = new StringBuilder(n).append(value, 0, i);
            }
            if (!drop && out != null) {
                out.append(c);
            }
        }
        return out == null ? value : out.toString();
    }

    @Configuration
    static class JsonStrings {

        @Bean
        JsonMapperBuilderCustomizer strippedStrings() {
            SimpleModule module = new SimpleModule("stripped-strings");
            module.addDeserializer(String.class, new StringDeserializer() {
                @Override
                public String deserialize(JsonParser p, DeserializationContext ctxt) throws JacksonException {
                    return strip(super.deserialize(p, ctxt));
                }
            });
            return builder -> builder.addModule(module);
        }
    }

    @ControllerAdvice
    static class RequestStrings {

        @InitBinder
        void strings(WebDataBinder binder) {
            binder.registerCustomEditor(String.class, new PropertyEditorSupport() {
                @Override
                public void setAsText(String text) {
                    setValue(strip(text));
                }

                @Override
                public String getAsText() {
                    Object value = getValue();
                    return value == null ? "" : value.toString();
                }
            });
        }
    }
}
