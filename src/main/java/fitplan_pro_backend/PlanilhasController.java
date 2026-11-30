package fitplan_pro_backend;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

@RestController
@RequestMapping("/api/planilhas")
@CrossOrigin(origins = "*")
public class PlanilhasController {

    private static final List<Map<String, Object>> planilhasDB =
            new ArrayList<>();

    // US03: id da planilha -> mídias, na ordem dos exercícios.
    // Sempre acessado dentro de synchronized (planilhasDB).
    private static final Map<Long, List<Map<String, String>>> midiasDB =
            new HashMap<>();

    private static final AtomicLong contadorId = new AtomicLong(2);

    private static final int CICLO_MAXIMO_DIAS = 365;

    private static final int LIMITE_MIDIAS = 500;
    private static final int TAMANHO_MAXIMO_NOME = 200;
    private static final int TAMANHO_MAXIMO_URL = 2048;

    // US05: campos opcionais de prazo no formato AAAA-MM-DD
    private static final List<String> CAMPOS_DATA_PRAZO =
            List.of("dataVencimento", "dataValidade", "dataInicio");

    // Prazo padrão (em dias) para atualizar uma planilha
    @Value("${fitplan.planilhas.ciclo-dias:30}")
    private int cicloPadraoDias = 30;

    // Quantos dias antes do vencimento o alerta começa
    @Value("${fitplan.planilhas.dias-aviso:7}")
    private int diasAviso = 7;

    static {
        Map<String, Object> p1 = new HashMap<>();
        p1.put("id", 1L);
        p1.put("titulo", "Treino A - Hipertrofia");
        p1.put("foco", "Peito e Tríceps");
        p1.put("nivel", "Intermediário");
        p1.put("genero", "Todos");
        p1.put("exercicios", 4);
        // Data de exemplo: aparece como VENCIDA no ciclo de 30 dias
        p1.put("dataAtualizacao", LocalDate.now().minusDays(35).toString());

        Map<String, Object> p2 = new HashMap<>();
        p2.put("id", 2L);
        p2.put("titulo", "Treino B - Membros Inferiores");
        p2.put("foco", "Quadríceps e Glúteos");
        p2.put("nivel", "Iniciante");
        p2.put("genero", "Feminino");
        p2.put("exercicios", 5);
        // Data de exemplo: aparece como PROXIMA_DO_VENCIMENTO
        p2.put("dataAtualizacao", LocalDate.now().minusDays(25).toString());

        planilhasDB.add(p1);
        planilhasDB.add(p2);
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> listar() {
        synchronized (planilhasDB) {
            List<Map<String, Object>> copia = new ArrayList<>();

            for (Map<String, Object> planilha : planilhasDB) {
                copia.add(comAlerta(planilha));
            }

            return ResponseEntity.ok(copia);
        }
    }

    // Somente as planilhas vencidas ou próximas do vencimento
    @GetMapping("/alertas")
    public ResponseEntity<List<Map<String, Object>>> listarAlertas() {
        synchronized (planilhasDB) {
            List<Map<String, Object>> alertas = new ArrayList<>();

            for (Map<String, Object> planilha : planilhasDB) {
                Map<String, Object> copia = comAlerta(planilha);

                if (Boolean.TRUE.equals(copia.get("exibirAlerta"))) {
                    alertas.add(copia);
                }
            }

            return ResponseEntity.ok(alertas);
        }
    }

    @PostMapping
    public ResponseEntity<?> criar(
            @RequestBody Map<String, Object> dados) {

        if (dados == null || !textoValido(dados.get("titulo"))
                || !textoValido(dados.get("foco"))) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", "Título e foco são obrigatórios")
            );
        }

        if (!cicloValido(dados.get("cicloDias"))) {
            return erroCiclo();
        }

        String erroPrazo = validarPrazo(dados);

        if (erroPrazo != null) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", erroPrazo)
            );
        }

        // Opcional: sem este campo, a planilha começa o ciclo hoje
        LocalDate dataAtualizacao = LocalDate.now();

        if (dados.get("dataAtualizacao") != null) {
            dataAtualizacao = lerData(dados.get("dataAtualizacao"));

            if (dataAtualizacao == null
                    || dataAtualizacao.isAfter(LocalDate.now())) {
                return ResponseEntity.badRequest().body(Map.of(
                        "error",
                        "dataAtualizacao deve estar no formato AAAA-MM-DD "
                                + "e não pode ser futura"
                ));
            }
        }

        Map<String, Object> nova = new HashMap<>();
        nova.put("id", contadorId.incrementAndGet());
        nova.put("titulo", dados.get("titulo"));
        nova.put("foco", dados.get("foco"));
        nova.put("nivel", valorOuPadrao(dados.get("nivel"), "Iniciante"));
        nova.put("genero", valorOuPadrao(dados.get("genero"), "Todos"));
        nova.put("exercicios", numeroOuZero(dados.get("exercicios")));
        nova.put("dataAtualizacao", dataAtualizacao.toString());

        if (dados.get("cicloDias") != null) {
            nova.put("cicloDias", numeroOuZero(dados.get("cicloDias")));
        }

        aplicarPrazo(nova, dados);

        synchronized (planilhasDB) {
            planilhasDB.add(nova);
        }

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(comAlerta(nova));
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> editar(
            @PathVariable Long id,
            @RequestBody Map<String, Object> dados) {

        if (dados == null || !textoValido(dados.get("titulo"))
                || !textoValido(dados.get("foco"))) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", "Título e foco são obrigatórios")
            );
        }

        if (!cicloValido(dados.get("cicloDias"))) {
            return erroCiclo();
        }

        String erroPrazo = validarPrazo(dados);

        if (erroPrazo != null) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", erroPrazo)
            );
        }

        synchronized (planilhasDB) {
            Map<String, Object> planilha = buscarPorId(id);

            if (planilha != null) {
                planilha.put("titulo", dados.get("titulo"));
                planilha.put("foco", dados.get("foco"));

                // Campos ausentes mantêm o valor que já estava salvo
                planilha.put("nivel", valorOuPadrao(
                        dados.get("nivel"),
                        (String) planilha.get("nivel")));
                planilha.put("genero", valorOuPadrao(
                        dados.get("genero"),
                        (String) planilha.get("genero")));

                if (dados.get("exercicios") != null) {
                    planilha.put("exercicios",
                            numeroOuZero(dados.get("exercicios")));
                }

                if (dados.get("cicloDias") != null) {
                    planilha.put("cicloDias",
                            numeroOuZero(dados.get("cicloDias")));
                }

                aplicarPrazo(planilha, dados);

                // Toda edição reinicia o ciclo de atualização
                planilha.put("dataAtualizacao",
                        LocalDate.now().toString());

                return ResponseEntity.ok(comAlerta(planilha));
            }
        }

        return ResponseEntity.notFound().build();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> excluir(@PathVariable Long id) {
        synchronized (planilhasDB) {
            boolean removida = planilhasDB.removeIf(
                    planilha ->
                            id.equals(((Number) planilha.get("id")).longValue())
            );

            if (!removida) {
                return ResponseEntity.notFound().build();
            }

            midiasDB.remove(id);
        }

        return ResponseEntity.noContent().build();
    }

    // US03: lista as mídias da planilha (lista vazia se não houver)
    @GetMapping("/{id}/midias")
    public ResponseEntity<List<Map<String, String>>> listarMidias(
            @PathVariable Long id) {

        synchronized (planilhasDB) {
            if (buscarPorId(id) == null) {
                return ResponseEntity.notFound().build();
            }

            return ResponseEntity.ok(
                    copiarMidias(midiasDB.getOrDefault(id, List.of()))
            );
        }
    }

    // US03: substitui toda a lista de mídias da planilha
    @PutMapping("/{id}/midias")
    public ResponseEntity<?> salvarMidias(
            @PathVariable Long id,
            @RequestBody List<Map<String, Object>> dados) {

        if (dados == null || dados.size() > LIMITE_MIDIAS) {
            return erroMidia(
                    "Envie uma lista com no máximo " + LIMITE_MIDIAS + " itens"
            );
        }

        List<Map<String, String>> midias = new ArrayList<>();

        for (int indice = 0; indice < dados.size(); indice++) {
            Map<String, Object> item = dados.get(indice);
            String prefixo = "Item " + (indice + 1) + ": ";

            if (item == null) {
                return erroMidia(prefixo + "deve ser um objeto com nome e url");
            }

            Object nomeInformado = item.get("nome");
            Object urlInformada = item.get("url");

            if ((nomeInformado != null && !(nomeInformado instanceof String))
                    || (urlInformada != null
                    && !(urlInformada instanceof String))) {
                return erroMidia(prefixo + "nome e url devem ser textos");
            }

            String nome = textoOuVazio(nomeInformado);
            String url = textoOuVazio(urlInformada);

            if (nome.length() > TAMANHO_MAXIMO_NOME
                    || url.length() > TAMANHO_MAXIMO_URL) {
                return erroMidia(prefixo + "nome ou url muito longo");
            }

            // Itens vazios são aceitos para manter a posição de cada exercício
            if (!url.isEmpty() && !urlValida(url)) {
                return erroMidia(
                        prefixo + "url deve começar com http://, https:// ou /"
                );
            }

            Map<String, String> midia = new LinkedHashMap<>();
            midia.put("nome", nome);
            midia.put("url", url);
            midias.add(midia);
        }

        synchronized (planilhasDB) {
            if (buscarPorId(id) == null) {
                return ResponseEntity.notFound().build();
            }

            midiasDB.put(id, midias);

            return ResponseEntity.ok(copiarMidias(midias));
        }
    }

    // Deve ser chamado dentro de synchronized (planilhasDB)
    private Map<String, Object> buscarPorId(Long id) {
        for (Map<String, Object> planilha : planilhasDB) {
            if (id.equals(((Number) planilha.get("id")).longValue())) {
                return planilha;
            }
        }

        return null;
    }

    private List<Map<String, String>> copiarMidias(
            List<Map<String, String>> midias) {

        List<Map<String, String>> copia = new ArrayList<>();

        for (Map<String, String> midia : midias) {
            copia.add(new LinkedHashMap<>(midia));
        }

        return copia;
    }

    private boolean urlValida(String url) {
        String minuscula = url.toLowerCase(java.util.Locale.ROOT);

        return minuscula.startsWith("http://")
                || minuscula.startsWith("https://")
                || (url.startsWith("/") && !url.startsWith("//"));
    }

    private String textoOuVazio(Object valor) {
        return valor instanceof String texto ? texto.trim() : "";
    }

    private ResponseEntity<Map<String, String>> erroMidia(String mensagem) {
        return ResponseEntity.badRequest().body(Map.of("error", mensagem));
    }

    // Retorna a mensagem de erro ou null quando os campos de prazo são válidos
    private String validarPrazo(Map<String, Object> dados) {
        for (String campo : CAMPOS_DATA_PRAZO) {
            Object valor = dados.get(campo);

            if (!vazio(valor) && lerData(valor) == null) {
                return campo + " deve estar no formato AAAA-MM-DD";
            }
        }

        Object duracao = dados.get("duracaoDias");

        if (!vazio(duracao) && !cicloValido(duracao)) {
            return "duracaoDias deve ser um número entre 1 e "
                    + CICLO_MAXIMO_DIAS;
        }

        return null;
    }

    // Campo ausente ou null: mantém o valor salvo.
    // Texto vazio (""): remove o valor de propósito.
    private void aplicarPrazo(
            Map<String, Object> planilha,
            Map<String, Object> dados) {

        for (String campo : CAMPOS_DATA_PRAZO) {
            Object valor = dados.get(campo);

            if (valor == null) {
                continue;
            }

            if (vazio(valor)) {
                planilha.remove(campo);
            } else {
                planilha.put(campo, lerData(valor).toString());
            }
        }

        Object duracao = dados.get("duracaoDias");

        if (duracao == null) {
            return;
        }

        if (vazio(duracao)) {
            planilha.remove("duracaoDias");
        } else {
            planilha.put("duracaoDias", numeroOuZero(duracao));
        }
    }

    private boolean vazio(Object valor) {
        return valor == null
                || (valor instanceof String texto && texto.isBlank());
    }

    // Prioridade: dataVencimento, dataValidade, dataInicio + duracaoDias
    // e, por último, o ciclo contado a partir de dataAtualizacao
    private LocalDate calcularProximaAtualizacao(
            Map<String, Object> planilha,
            int ciclo) {

        if (planilha.get("dataVencimento") instanceof String vencimento) {
            return LocalDate.parse(vencimento);
        }

        if (planilha.get("dataValidade") instanceof String validade) {
            return LocalDate.parse(validade);
        }

        if (planilha.get("dataInicio") instanceof String inicio
                && planilha.get("duracaoDias") instanceof Number duracao) {
            return LocalDate.parse(inicio).plusDays(duracao.intValue());
        }

        return LocalDate
                .parse((String) planilha.get("dataAtualizacao"))
                .plusDays(ciclo);
    }

    // Copia a planilha e calcula os campos de alerta com base na data atual
    private Map<String, Object> comAlerta(Map<String, Object> planilha) {
        Map<String, Object> copia = new HashMap<>(planilha);

        int ciclo = planilha.get("cicloDias") instanceof Number numero
                ? numero.intValue()
                : cicloPadraoDias;

        LocalDate hoje = LocalDate.now();
        LocalDate proxima = calcularProximaAtualizacao(planilha, ciclo);

        long diasRestantes = ChronoUnit.DAYS.between(hoje, proxima);

        String status;
        String alerta = null;

        if (diasRestantes < 0) {
            status = "VENCIDA";
            alerta = "Planilha vencida há " + dias(-diasRestantes)
                    + ". Atualize o treino.";
        } else if (diasRestantes <= diasAviso) {
            status = "PROXIMA_DO_VENCIMENTO";
            alerta = diasRestantes == 0
                    ? "A planilha vence hoje. Atualize o treino."
                    : "A planilha vence em " + dias(diasRestantes) + ".";
        } else {
            status = "EM_DIA";
        }

        copia.put("cicloDias", ciclo);
        copia.put("proximaAtualizacao", proxima.toString());
        copia.put("diasRestantes", diasRestantes);
        copia.put("statusAtualizacao", status);
        copia.put("exibirAlerta", alerta != null);
        copia.put("alertaAtualizacao", alerta);

        return copia;
    }

    private String dias(long quantidade) {
        return quantidade + (quantidade == 1 ? " dia" : " dias");
    }

    private boolean cicloValido(Object valor) {
        if (valor == null) {
            return true;
        }

        int ciclo = numeroOuZero(valor);

        return ciclo >= 1 && ciclo <= CICLO_MAXIMO_DIAS;
    }

    private ResponseEntity<Map<String, String>> erroCiclo() {
        return ResponseEntity.badRequest().body(Map.of(
                "error",
                "cicloDias deve ser um número entre 1 e " + CICLO_MAXIMO_DIAS
        ));
    }

    private LocalDate lerData(Object valor) {
        try {
            return LocalDate.parse(String.valueOf(valor));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private boolean textoValido(Object valor) {
        return valor instanceof String texto && !texto.isBlank();
    }

    private String valorOuPadrao(Object valor, String padrao) {
        if (valor instanceof String texto && !texto.isBlank()) {
            return texto;
        }
        return padrao;
    }

    private int numeroOuZero(Object valor) {
        if (valor instanceof Number numero) {
            return Math.max(0, numero.intValue());
        }

        try {
            return Math.max(0, Integer.parseInt(String.valueOf(valor)));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}