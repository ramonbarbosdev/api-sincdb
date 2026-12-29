package com.api_sincdb.domain.operacao.service;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.api_sincdb.util.ChavePrimariaSync;
import com.api_sincdb.util.ChavePrimariaSync.AssinaturaRegistro;
import com.api_sincdb.util.MetadadosColunaPostgres;
import com.api_sincdb.util.UtilsSync;

@Service
public class AtualizarDadosService {

    @Autowired
    private InsertSqlBuilderService insertSqlBuilderService;

    @Autowired
    private UtilsSync utilsSync;

    public List<String> verificarConsistenciaRegistros(
            Connection conexaoLocal,
            Connection conexaoCloud,
            String tabela,
            List<String> pkColumns) throws SQLException {

        if (pkColumns == null || pkColumns.isEmpty()) {
            return List.of();
        }

        Map<String, AssinaturaRegistro> localIds = ChavePrimariaSync.carregarChavesEAssinatura(
                conexaoLocal, tabela, pkColumns);
        Map<String, AssinaturaRegistro> cloudIds = ChavePrimariaSync.carregarChavesEAssinatura(
                conexaoCloud, tabela, pkColumns);

        Set<String> desconhecidos = new LinkedHashSet<>(localIds.keySet());
        desconhecidos.removeAll(cloudIds.keySet());

        Set<String> extras = new LinkedHashSet<>(cloudIds.keySet());
        extras.removeAll(localIds.keySet());

        Set<String> divergentes = ChavePrimariaSync.chavesDivergentes(localIds, cloudIds);

        List<String> sql = new ArrayList<>();
        sql.addAll(registroDesconhecidoEmLote(tabela, valoresDe(localIds, desconhecidos), pkColumns));
        sql.addAll(registroDivergenteEmLote(conexaoCloud, tabela, valoresDe(cloudIds, divergentes), pkColumns));
        sql.addAll(registroExtraEmLote(conexaoCloud, tabela, valoresDe(cloudIds, extras), pkColumns));
        return sql;
    }

    public List<String> registroDesconhecidoEmLote(
            String tabela,
            List<List<Object>> idsDesconhecidos,
            List<String> pkColumns) {

        if (idsDesconhecidos.isEmpty()) {
            return List.of();
        }

        List<String> deletes = new ArrayList<>();
        for (List<List<Object>> lote : ChavePrimariaSync.particionar(idsDesconhecidos)) {
            deletes.add("DELETE FROM " + tabela + " WHERE " + ChavePrimariaSync.clausulaIn(pkColumns, lote));
        }
        return deletes;
    }

    public List<String> registroExtraEmLote(
            Connection conexaoCloud,
            String tabela,
            List<List<Object>> idsExtras,
            List<String> pkColumns) throws SQLException {

        if (idsExtras.isEmpty()) {
            return List.of();
        }

        List<String> inserts = new ArrayList<>();
        String schema = utilsSync.extrairSchema(tabela);
        String nomeTabela = utilsSync.extrairTabela(tabela);
        Set<String> colunasGeradas = MetadadosColunaPostgres.carregarNomesColunasGeradas(
                conexaoCloud, schema, nomeTabela);

        for (List<List<Object>> lote : ChavePrimariaSync.particionar(idsExtras)) {
            String sql = "SELECT * FROM " + tabela + " WHERE " + ChavePrimariaSync.clausulaIn(pkColumns, lote);
            try (Statement stmt = conexaoCloud.createStatement();
                    ResultSet rs = stmt.executeQuery(sql)) {
                while (rs.next()) {
                    inserts.add(insertSqlBuilderService.construirInsertSQL(
                            tabela, rs, colunasGeradas, pkColumns));
                }
            }
        }

        return inserts;
    }

    public List<String> registroDivergenteEmLote(
            Connection conexaoCloud,
            String tabela,
            List<List<Object>> idsDivergentes,
            List<String> pkColumns) throws SQLException {

        if (idsDivergentes.isEmpty()) {
            return List.of();
        }

        List<String> updates = new ArrayList<>();
        String schema = utilsSync.extrairSchema(tabela);
        String nomeTabela = utilsSync.extrairTabela(tabela);
        Set<String> colunasGeradas = MetadadosColunaPostgres.carregarNomesColunasGeradas(
                conexaoCloud, schema, nomeTabela);

        for (List<List<Object>> lote : ChavePrimariaSync.particionar(idsDivergentes)) {
            String sql = "SELECT * FROM " + tabela + " WHERE " + ChavePrimariaSync.clausulaIn(pkColumns, lote);
            try (Statement stmt = conexaoCloud.createStatement();
                    ResultSet rs = stmt.executeQuery(sql)) {
                while (rs.next()) {
                    String update = insertSqlBuilderService.construirUpdateSQL(
                            tabela, rs, colunasGeradas, pkColumns);
                    if (update != null && !update.isBlank()) {
                        updates.add(update);
                    }
                }
            }
        }

        return updates;
    }

    private static List<List<Object>> valoresDe(Map<String, AssinaturaRegistro> origem, Set<String> chaves) {
        List<List<Object>> valores = new ArrayList<>(chaves.size());
        for (String chave : chaves) {
            AssinaturaRegistro registro = origem.get(chave);
            if (registro != null) {
                valores.add(registro.pk());
            }
        }
        return valores;
    }

}
