package com.api_sincdb.domain.operacao.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

class InsertSqlBuilderServiceTest {

    private final InsertSqlBuilderService service = new InsertSqlBuilderService();

    @Test
    void indicesColunasInclusas_omiteColunasGeradas() throws SQLException {
        ResultSetMetaData meta = mock(ResultSetMetaData.class);
        when(meta.getColumnCount()).thenReturn(3);
        when(meta.getColumnName(1)).thenReturn("id");
        when(meta.getColumnName(2)).thenReturn("ds_nu_acervo_digitos");
        when(meta.getColumnName(3)).thenReturn("nm_acervo");

        List<Integer> indices = InsertSqlBuilderService.indicesColunasInclusas(
                meta,
                Set.of("ds_nu_acervo_digitos"));

        assertEquals(List.of(1, 3), indices);
    }

    @Test
    void clausulaOnConflict_geraUpsertExcetoPk() throws SQLException {
        ResultSetMetaData meta = mock(ResultSetMetaData.class);
        when(meta.getColumnName(1)).thenReturn("id_tipocontabanco");
        when(meta.getColumnName(2)).thenReturn("nm_tipocontabanco");
        when(meta.getColumnName(3)).thenReturn("cd_tipocontabanco");

        String sql = InsertSqlBuilderService.clausulaOnConflict(
                List.of("id_tipocontabanco"),
                Set.of("id_tipocontabanco", "nm_tipocontabanco", "cd_tipocontabanco"),
                meta,
                List.of(1, 2, 3));

        assertEquals(
                " ON CONFLICT (id_tipocontabanco) DO UPDATE SET nm_tipocontabanco = EXCLUDED.nm_tipocontabanco, cd_tipocontabanco = EXCLUDED.cd_tipocontabanco",
                sql);
    }

    @Test
    void construirUpdateSQL_preencheColunaNulaMantendoPk() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        ResultSetMetaData meta = mock(ResultSetMetaData.class);
        when(rs.getMetaData()).thenReturn(meta);
        when(meta.getColumnCount()).thenReturn(4);
        when(meta.getColumnName(1)).thenReturn("id_liquidacaodoc");
        when(meta.getColumnName(2)).thenReturn("nu_documento");
        when(meta.getColumnName(3)).thenReturn("vl_total");
        when(meta.getColumnName(4)).thenReturn("id_servicotributado");
        when(meta.getColumnTypeName(1)).thenReturn("int8");
        when(meta.getColumnTypeName(2)).thenReturn("varchar");
        when(meta.getColumnTypeName(3)).thenReturn("numeric");
        when(meta.getColumnTypeName(4)).thenReturn("int8");

        when(rs.getObject(1)).thenReturn(10L);
        when(rs.getObject(2)).thenReturn("822811");
        when(rs.getObject(3)).thenReturn(new BigDecimal("66.35"));
        when(rs.getObject(4)).thenReturn(99L);
        when(rs.getObject("id_liquidacaodoc")).thenReturn(10L);

        String sql = service.construirUpdateSQL(
                "public.liquidacao_documento",
                rs,
                Set.of(),
                List.of("id_liquidacaodoc"));

        assertEquals(
                "UPDATE public.liquidacao_documento SET nu_documento = '822811', vl_total = 66.35, id_servicotributado = 99 WHERE id_liquidacaodoc = 10;",
                sql);
    }
}
