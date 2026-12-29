package com.api_sincdb.domain.operacao.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class AtualizarDadosServiceTest {

    private final AtualizarDadosService service = new AtualizarDadosService();

    @Test
    void registroDesconhecidoEmLote_geraDeletePorPkComposta() {
        List<String> sql = service.registroDesconhecidoEmLote(
                "public.item",
                List.of(List.of(1, "A"), List.of(1, "B")),
                List.of("id_orgao", "cd_item"));

        assertEquals(1, sql.size());
        assertEquals(
                "DELETE FROM public.item WHERE (id_orgao, cd_item) IN ((1, 'A'), (1, 'B'))",
                sql.get(0));
    }

    @Test
    void registroDesconhecidoEmLote_geraDeletePorUuid() {
        UUID id = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        List<String> sql = service.registroDesconhecidoEmLote(
                "public.pessoa",
                List.of(List.of(id)),
                List.of("id_pessoa"));

        assertEquals(
                "DELETE FROM public.pessoa WHERE id_pessoa IN ('aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee')",
                sql.get(0));
    }

    @Test
    void registroDesconhecidoEmLote_retornaVazioQuandoNaoHaIds() {
        assertTrue(service.registroDesconhecidoEmLote("public.foo", List.of(), List.of("id")).isEmpty());
    }
}
