package com.vhdllearn.ufbr.board;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import com.vhdllearn.ufbr.model.Board;

/** Conversión entre el YAML de una tarjeta y el modelo. */
public final class BoardYaml {

    static final YAMLMapper MAPPER = YAMLMapper.builder()
            .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
            .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES)
            .enable(YAMLGenerator.Feature.ALWAYS_QUOTE_NUMBERS_AS_STRINGS)
            .enable(YAMLGenerator.Feature.INDENT_ARRAYS_WITH_INDICATOR)
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .serializationInclusion(JsonInclude.Include.NON_NULL)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private BoardYaml() {
    }

    public static String write(Board board) {
        try {
            return MAPPER.writeValueAsString(board);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("No se pudo serializar la tarjeta " + board.id(), ex);
        }
    }

    static JsonNode tree(String yaml) throws JsonProcessingException {
        return MAPPER.readTree(yaml);
    }

    static Board bind(JsonNode tree) throws JsonProcessingException {
        return MAPPER.treeToValue(tree, Board.class);
    }
}
