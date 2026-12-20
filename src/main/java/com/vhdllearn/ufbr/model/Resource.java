package com.vhdllearn.ufbr.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.vhdllearn.ufbr.model.Enums.ActiveLevel;
import com.vhdllearn.ufbr.model.Enums.Direction;
import com.vhdllearn.ufbr.model.Enums.Pull;
import com.vhdllearn.ufbr.model.Enums.ResourceKind;
import java.util.List;

/**
 * Recurso de la tarjeta: un grupo de pines con una función (LEDs, botones,
 * un conector Pmod, un LED RGB...).
 *
 * <p>Si los pines llevan {@code index} es un vector (bit {@code i} del puerto
 * VHDL ↔ pin con {@code index = i}); si llevan {@code signal}, un recurso
 * compuesto; si no llevan ninguno, un recurso de un solo bit.
 *
 * @param description texto libre (de dónde sale el grupo), o {@code null}
 */
public record Resource(
        String id,
        ResourceKind kind,
        String description,
        Fact<Direction> direction,
        Fact<ActiveLevel> activeLevel,
        Fact<Pull> pull,
        List<PinSpec> pins) {

    @JsonIgnore
    public boolean isVector() {
        return !pins.isEmpty() && pins.stream().allMatch(p -> p.index() != null);
    }

    @JsonIgnore
    public int width() {
        return pins.size();
    }
}
