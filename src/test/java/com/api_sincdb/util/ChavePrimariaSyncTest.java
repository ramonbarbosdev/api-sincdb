package com.api_sincdb.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.api_sincdb.util.ChavePrimariaSync.AssinaturaRegistro;

class ChavePrimariaSyncTest {

    @Test
    void chave_distingueComposicaoDePk() {
        String primeira = ChavePrimariaSync.chave(List.of(1, 10));
        String segunda = ChavePrimariaSync.chave(List.of(1, 20));
        String repetida = ChavePrimariaSync.chave(List.of(1, 10));

        assertEquals(primeira, repetida);
        assertFalse(primeira.equals(segunda));
    }

    @Test
    void chave_normalizaUuid() {
        UUID id = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        assertEquals(id.toString(), ChavePrimariaSync.chave(List.of(id)));
    }

    @Test
    void literalSql_formataTiposComuns() {
        assertEquals("NULL", ChavePrimariaSync.literalSql(null));
        assertEquals("TRUE", ChavePrimariaSync.literalSql(true));
        assertEquals("42", ChavePrimariaSync.literalSql(42L));
        assertEquals("1.50", ChavePrimariaSync.literalSql(new BigDecimal("1.50")));
        assertEquals("'abc''def'", ChavePrimariaSync.literalSql("abc'def"));
        assertEquals("'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee'",
                ChavePrimariaSync.literalSql(UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")));
    }

    @Test
    void clausulaIn_pkSimples() {
        String sql = ChavePrimariaSync.clausulaIn(
                List.of("id_pessoa"),
                List.of(List.of(1L), List.of(2L)));
        assertEquals("id_pessoa IN (1, 2)", sql);
    }

    @Test
    void clausulaIn_pkCompostaEUuid() {
        UUID id = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        String sql = ChavePrimariaSync.clausulaIn(
                List.of("id_orgao", "id_registro"),
                List.of(List.of(1, id), List.of(1, UUID.fromString("ffffffff-bbbb-cccc-dddd-eeeeeeeeeeee"))));
        assertEquals(
                "(id_orgao, id_registro) IN ((1, 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee'), (1, 'ffffffff-bbbb-cccc-dddd-eeeeeeeeeeee'))",
                sql);
    }

    @Test
    void particionar_respeitaTamanhoDoLote() {
        List<List<Object>> valores = new java.util.ArrayList<>();
        for (int i = 0; i < 501; i++) {
            valores.add(List.of(i));
        }
        List<List<List<Object>>> lotes = ChavePrimariaSync.particionar(valores);
        assertEquals(2, lotes.size());
        assertEquals(500, lotes.get(0).size());
        assertEquals(1, lotes.get(1).size());
    }

    @Test
    void temScriptsPendentes_ignoraMapaVazioEComentarios() {
        assertFalse(SyncCacheKeys.temScriptsPendentes(null));
        assertFalse(SyncCacheKeys.temScriptsPendentes(java.util.Map.of()));
        assertFalse(SyncCacheKeys.temScriptsPendentes(java.util.Map.of(
                "Criacao", List.of(),
                "Atualizacao", List.of("  ", "-- FK pendente"))));
        assertTrue(SyncCacheKeys.temScriptsPendentes(java.util.Map.of(
                "Criacao", List.of("INSERT INTO public.foo VALUES (1);"))));
    }

    @Test
    void chavesDivergentes_detectaConteudoDiferenteComMesmaPk() {
        AssinaturaRegistro local = new AssinaturaRegistro(List.of(10L), "hash-local");
        AssinaturaRegistro cloud = new AssinaturaRegistro(List.of(10L), "hash-cloud");
        AssinaturaRegistro igual = new AssinaturaRegistro(List.of(11L), "mesmo");

        Set<String> divergentes = ChavePrimariaSync.chavesDivergentes(
                Map.of("10", local, "11", igual),
                Map.of("10", cloud, "11", igual, "12", new AssinaturaRegistro(List.of(12L), "novo")));

        assertEquals(Set.of("10"), divergentes);
    }
}
