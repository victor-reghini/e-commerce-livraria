package com.livraria.ecommerce.domain.model.company;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Município da tabela do IBGE. A nota fiscal exige o código, não só o nome. */
public record Municipality(String code, String state, String name) {

    private static final String BRASILIA = "Brasília";
    private static final Map<String, Municipality> ALL = load();

    /** Ignora acento, maiúscula e pontuação, e aceita texto extra depois da cidade ("Campinas, São Paulo, Brasil"). */
    public static Optional<Municipality> find(String city, String state) {
        if (city == null || state == null) {
            return Optional.empty();
        }
        // O DF tem um município só: Taguatinga, Ceilândia e as demais são regiões de Brasília
        String name = "DF".equalsIgnoreCase(state.trim()) ? BRASILIA : city;
        return Optional.ofNullable(ALL.get(key(name, state)))
                .or(() -> Optional.ofNullable(ALL.get(key(name.split("[,/(]| - ", 2)[0], state))));
    }

    /** Os dois primeiros dígitos do código são o código da UF. */
    public String stateCode() {
        return code.substring(0, 2);
    }

    private static String key(String city, String state) {
        String plain = Normalizer.normalize(city, Normalizer.Form.NFD).toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        return state.trim().toUpperCase(Locale.ROOT) + ";" + plain;
    }

    private static Map<String, Municipality> load() {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                Municipality.class.getResourceAsStream("/fiscal/municipios-ibge.csv")), StandardCharsets.UTF_8))) {
            Map<String, Municipality> all = new HashMap<>();
            reader.lines().map(line -> line.split(";")).forEach(f -> all.put(key(f[2], f[1]), new Municipality(f[0], f[1], f[2])));
            return Map.copyOf(all);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
