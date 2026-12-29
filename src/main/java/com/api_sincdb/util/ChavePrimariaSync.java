package com.api_sincdb.util;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import org.postgresql.util.PGobject;

public final class ChavePrimariaSync {

    private static final int TAMANHO_LOTE = 500;
    private static final char SEPARADOR = '\u001F';

    private ChavePrimariaSync() {
    }

    public static List<String> listarColunas(Connection conexao, String schema, String nomeTabela)
            throws SQLException {
        TreeMap<Integer, String> porOrdem = new TreeMap<>();
        DatabaseMetaData meta = conexao.getMetaData();
        try (ResultSet rs = meta.getPrimaryKeys(null, schema, nomeTabela)) {
            while (rs.next()) {
                String coluna = rs.getString("COLUMN_NAME");
                if (coluna == null || coluna.isBlank()) {
                    continue;
                }
                porOrdem.put(rs.getInt("KEY_SEQ"), coluna);
            }
        }
        return new ArrayList<>(porOrdem.values());
    }

    public record AssinaturaRegistro(List<Object> pk, String hash) {
    }

    public static Map<String, List<Object>> carregarChaves(
            Connection conexao,
            String tabela,
            List<String> colunas) throws SQLException {
        Map<String, AssinaturaRegistro> assinaturas = carregarChavesEAssinatura(conexao, tabela, colunas);
        Map<String, List<Object>> chaves = new LinkedHashMap<>();
        for (Map.Entry<String, AssinaturaRegistro> entrada : assinaturas.entrySet()) {
            chaves.put(entrada.getKey(), entrada.getValue().pk());
        }
        return chaves;
    }

    public static Map<String, AssinaturaRegistro> carregarChavesEAssinatura(
            Connection conexao,
            String tabela,
            List<String> colunas) throws SQLException {
        Map<String, AssinaturaRegistro> chaves = new LinkedHashMap<>();
        if (colunas == null || colunas.isEmpty()) {
            return chaves;
        }

        String sql = "SELECT " + String.join(", ", colunas)
                + ", md5(CAST(t AS text)) AS __sincdb_hash FROM " + tabela + " t";
        try (Statement stmt = conexao.createStatement();
                ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                List<Object> valores = new ArrayList<>(colunas.size());
                for (String coluna : colunas) {
                    valores.add(rs.getObject(coluna));
                }
                String hash = rs.getString("__sincdb_hash");
                chaves.put(chave(valores), new AssinaturaRegistro(valores, hash));
            }
        }
        return chaves;
    }

    public static Set<String> chavesDivergentes(
            Map<String, AssinaturaRegistro> local,
            Map<String, AssinaturaRegistro> cloud) {
        Set<String> divergentes = new LinkedHashSet<>();
        if (local == null || cloud == null) {
            return divergentes;
        }
        for (Map.Entry<String, AssinaturaRegistro> entrada : cloud.entrySet()) {
            AssinaturaRegistro localRegistro = local.get(entrada.getKey());
            if (localRegistro == null) {
                continue;
            }
            if (!Objects.equals(localRegistro.hash(), entrada.getValue().hash())) {
                divergentes.add(entrada.getKey());
            }
        }
        return divergentes;
    }

    public static String chave(List<Object> valores) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < valores.size(); i++) {
            if (i > 0) {
                sb.append(SEPARADOR);
            }
            Object valor = valores.get(i);
            sb.append(valor == null ? "" : normalizar(valor));
        }
        return sb.toString();
    }

    public static String clausulaIn(List<String> colunas, List<List<Object>> valores) {
        if (colunas.size() == 1) {
            StringBuilder in = new StringBuilder(colunas.get(0)).append(" IN (");
            for (int i = 0; i < valores.size(); i++) {
                if (i > 0) {
                    in.append(", ");
                }
                in.append(literalSql(valores.get(i).get(0)));
            }
            return in.append(")").toString();
        }

        StringBuilder in = new StringBuilder("(")
                .append(String.join(", ", colunas))
                .append(") IN (");
        for (int i = 0; i < valores.size(); i++) {
            if (i > 0) {
                in.append(", ");
            }
            in.append("(");
            List<Object> linha = valores.get(i);
            for (int c = 0; c < colunas.size(); c++) {
                if (c > 0) {
                    in.append(", ");
                }
                in.append(literalSql(linha.get(c)));
            }
            in.append(")");
        }
        return in.append(")").toString();
    }

    public static List<List<List<Object>>> particionar(List<List<Object>> valores) {
        List<List<List<Object>>> lotes = new ArrayList<>();
        if (valores == null || valores.isEmpty()) {
            return lotes;
        }
        for (int i = 0; i < valores.size(); i += TAMANHO_LOTE) {
            lotes.add(valores.subList(i, Math.min(i + TAMANHO_LOTE, valores.size())));
        }
        return lotes;
    }

    public static String literalSql(Object valor) {
        if (valor == null) {
            return "NULL";
        }
        if (valor instanceof Boolean b) {
            return b ? "TRUE" : "FALSE";
        }
        if (valor instanceof BigDecimal bd) {
            return bd.toPlainString();
        }
        if (valor instanceof Number) {
            return valor.toString();
        }
        if (valor instanceof UUID uuid) {
            return "'" + uuid + "'";
        }
        if (valor instanceof PGobject pg) {
            String conteudo = pg.getValue();
            if (conteudo == null) {
                return "NULL";
            }
            return "'" + escapar(conteudo) + "'";
        }
        return "'" + escapar(normalizar(valor)) + "'";
    }

    private static String normalizar(Object valor) {
        if (valor instanceof PGobject pg) {
            return pg.getValue() == null ? "" : pg.getValue();
        }
        if (valor instanceof BigDecimal bd) {
            return bd.toPlainString();
        }
        return String.valueOf(valor);
    }

    private static String escapar(String valor) {
        return valor.replace("'", "''");
    }
}
