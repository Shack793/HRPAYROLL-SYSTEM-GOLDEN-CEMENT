package com.pms.finance.platform;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.module.SimpleModule;

/** JSON helpers for jsonb columns, and the API rule that money travels as strings ("1240500.00"). */
@Component
public class Json {

    private final ObjectMapper mapper;

    public Json(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public String write(Object value) {
        return value == null ? null : mapper.writeValueAsString(value);
    }

    public <T> T read(String json, Class<T> type) {
        return json == null ? null : mapper.readValue(json, type);
    }

    public <T> T read(String json, TypeReference<T> type) {
        return json == null ? null : mapper.readValue(json, type);
    }

    public Map<String, Object> readMap(String json) {
        return json == null ? Map.of() : mapper.readValue(json, new TypeReference<Map<String, Object>>() {
        });
    }

    public List<Map<String, Object>> readList(String json) {
        return json == null ? List.of() : mapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {
        });
    }

    public <T> T convert(Object value, Class<T> type) {
        return mapper.convertValue(value, type);
    }

    @Configuration
    static class MoneyAsStrings {

        @Bean
        JsonMapperBuilderCustomizer decimalsAsStrings() {
            SimpleModule module = new SimpleModule("decimals-as-strings");
            module.addSerializer(BigDecimal.class, new ValueSerializer<>() {
                @Override
                public void serialize(BigDecimal value, JsonGenerator gen, SerializationContext ctxt) {
                    gen.writeString(value.toPlainString());
                }
            });
            return builder -> builder.addModule(module);
        }
    }
}
