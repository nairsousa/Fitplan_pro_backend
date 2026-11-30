package fitplan_pro_backend;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

@RestController
@RequestMapping("/api/avaliacoes")
@CrossOrigin(origins = "*")
public class AvaliacaoController {

    private static final List<Map<String, Object>> avaliacoesDB =
            new ArrayList<>();

    private static final AtomicLong contadorId = new AtomicLong(0);

    // Variação de peso (%) a partir da qual há tendência de alta ou queda
    private static final double LIMITE_VARIACAO_PERCENTUAL = 2.0;

    // Medidas opcionais enviadas pela tela de avaliação
    private static final List<String> MEDIDAS_OPCIONAIS = List.of(
            "cintura", "quadril", "braco", "coxa",
            "dobraAbdominal", "dobraTricipital"
    );

    private static final double LIMITE_MEDIDA = 500;

    // Aluno a ser consultado ou o erro que impede a consulta
    private record Filtro(
            String alunoId,
            ResponseEntity<Map<String, Object>> erro) {
    }

    @GetMapping
    public ResponseEntity<?> listar(
            @RequestParam(value = "alunoId", required = false)
            String alunoId,
            @RequestParam(value = "usuarioId", required = false)
            String usuarioId,
            @RequestHeader(value = "Authorization", required = false)
            String authorization) {

        Filtro filtro = resolverAluno(alunoId, usuarioId, authorization);

        if (filtro.erro() != null) {
            return filtro.erro();
        }

        synchronized (avaliacoesDB) {
            List<Map<String, Object>> copia = new ArrayList<>();

            for (Map<String, Object> avaliacao : avaliacoesDB) {
                // Sem filtro, mantém o comportamento anterior: lista tudo
                if (filtro.alunoId() == null || filtro.alunoId()
                        .equals(avaliacao.get("usuarioId"))) {
                    copia.add(new HashMap<>(avaliacao));
                }
            }

            return ResponseEntity.ok(copia);
        }
    }

    // Sugestão de foco de treino com base na evolução das avaliações
    @GetMapping("/sugestao")
    public ResponseEntity<Map<String, Object>> sugestao(
            @RequestParam(value = "alunoId", required = false)
            String alunoId,
            @RequestParam(value = "usuarioId", required = false)
            String usuarioId,
            @RequestHeader(value = "Authorization", required = false)
            String authorization) {

        Filtro filtro = resolverAluno(alunoId, usuarioId, authorization);

        if (filtro.erro() != null) {
            return filtro.erro();
        }

        synchronized (avaliacoesDB) {
            return ResponseEntity.ok(gerarSugestao(filtro.alunoId()));
        }
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> criar(
            @RequestBody Map<String, Object> dados,
            @RequestHeader(value = "Authorization", required = false)
            String authorization) {

        Map<String, Object> response = new HashMap<>();

        if (dados == null) {
            return erro(HttpStatus.BAD_REQUEST, "Dados não informados");
        }

        Filtro filtro = resolverAluno(
                dados.get("alunoId"),
                dados.get("usuarioId"),
                authorization
        );

        if (filtro.erro() != null) {
            return filtro.erro();
        }

        Object pesoObj = dados.get("peso");
        Object alturaObj = dados.get("altura");

        if (pesoObj == null || alturaObj == null) {
            return erro(HttpStatus.BAD_REQUEST,
                    "Peso e altura são obrigatórios");
        }

        double peso;
        double altura;

        try {
            peso = Double.parseDouble(pesoObj.toString());
            altura = Double.parseDouble(alturaObj.toString());
        } catch (NumberFormatException e) {
            return erro(HttpStatus.BAD_REQUEST,
                    "Peso e altura devem ser números válidos");
        }

        if (!Double.isFinite(peso) || !Double.isFinite(altura)
                || peso <= 0 || altura <= 0) {

            return erro(HttpStatus.BAD_REQUEST,
                    "Peso e altura devem ser maiores que zero");
        }

        if (peso > 500 || altura > 300) {
            return erro(HttpStatus.BAD_REQUEST,
                    "Confira os valores de peso e altura");
        }

        double alturaMetros = altura / 100.0;
        double imcCalculado = peso / (alturaMetros * alturaMetros);
        String imc = String.format(java.util.Locale.US, "%.1f", imcCalculado);

        Map<String, Object> nova = new HashMap<>();

        for (String campo : MEDIDAS_OPCIONAIS) {
            Object valor = dados.get(campo);

            if (valor == null || valor.toString().isBlank()) {
                continue;
            }

            Double medida = lerMedida(valor);

            if (medida == null) {
                return erro(HttpStatus.BAD_REQUEST,
                        campo + " deve ser um número maior que zero e até 500");
            }

            nova.put(campo, medida);
        }

        nova.put("id", contadorId.incrementAndGet());
        nova.put("peso", peso);
        nova.put("altura", altura);
        nova.put("imc", imc);
        nova.put("classificacao", classificarImc(Double.parseDouble(imc)));
        nova.put("data", LocalDate.now().toString());

        // Opcional: identifica o aluno avaliado
        String idAluno = filtro.alunoId();

        if (idAluno != null) {
            nova.put("alunoId", idAluno);
            nova.put("usuarioId", idAluno);
        }

        Map<String, Object> sugestao;

        synchronized (avaliacoesDB) {
            avaliacoesDB.add(0, nova);
            sugestao = gerarSugestao(idAluno);
        }

        response.put("message", "Avaliação criada com sucesso");
        response.put("avaliacao", new HashMap<>(nova));
        response.put("sugestao", sugestao);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> excluir(
            @PathVariable Long id,
            @RequestHeader(value = "Authorization", required = false)
            String authorization) {

        String alunoLogado = idDoAlunoLogado(authorization);

        synchronized (avaliacoesDB) {
            for (Map<String, Object> avaliacao : avaliacoesDB) {
                if (!id.equals(((Number) avaliacao.get("id")).longValue())) {
                    continue;
                }

                if (alunoLogado != null
                        && !alunoLogado.equals(avaliacao.get("usuarioId"))) {
                    return erro(HttpStatus.FORBIDDEN,
                            "Você só pode excluir as suas avaliações");
                }

                avaliacoesDB.remove(avaliacao);

                return ResponseEntity.noContent().build();
            }
        }

        return erro(HttpStatus.NOT_FOUND, "Avaliação não encontrada");
    }

    // Um usuário com função "Aluno" só acessa os próprios dados.
    // A proteção depende do token: veja fitplan.auth.obrigatoria.
    private Filtro resolverAluno(
            Object alunoId,
            Object usuarioId,
            String authorization) {

        String porAluno = normalizarId(alunoId);
        String porUsuario = normalizarId(usuarioId);

        if (porAluno != null && porUsuario != null
                && !porAluno.equals(porUsuario)) {
            return new Filtro(null, erro(HttpStatus.BAD_REQUEST,
                    "alunoId e usuarioId devem ser iguais"));
        }

        String solicitado = porAluno != null ? porAluno : porUsuario;
        String alunoLogado = idDoAlunoLogado(authorization);

        if (alunoLogado == null) {
            return new Filtro(solicitado, null);
        }

        if (solicitado != null && !alunoLogado.equals(solicitado)) {
            return new Filtro(null, erro(HttpStatus.FORBIDDEN,
                    "Você só pode acessar as suas avaliações"));
        }

        return new Filtro(alunoLogado, null);
    }

    // Retorna o id quando o token pertence a um Aluno; caso contrário, null
    private String idDoAlunoLogado(String authorization) {
        Map<String, Object> usuario = AuthController.buscarUsuarioPorToken(
                AuthController.extrairToken(authorization)
        );

        if (usuario == null || !"Aluno".equals(usuario.get("funcao"))) {
            return null;
        }

        return String.valueOf(usuario.get("id"));
    }

    private ResponseEntity<Map<String, Object>> erro(
            HttpStatus status,
            String mensagem) {

        Map<String, Object> response = new HashMap<>();
        response.put("error", mensagem);

        return ResponseEntity.status(status).body(response);
    }

    private Double lerMedida(Object valor) {
        try {
            double medida = Double.parseDouble(valor.toString());

            return Double.isFinite(medida) && medida > 0
                    && medida <= LIMITE_MEDIDA
                    ? medida
                    : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String classificarImc(double imc) {
        if (imc < 18.5) {
            return "Abaixo do peso";
        }

        if (imc < 25) {
            return "Peso normal";
        }

        return imc < 30 ? "Sobrepeso" : "Obesidade";
    }

    // Deve ser chamado dentro de synchronized (avaliacoesDB)
    private Map<String, Object> gerarSugestao(String usuarioId) {
        // A lista está ordenada da avaliação mais recente para a mais antiga
        List<Map<String, Object>> historico = avaliacoesDB.stream()
                .filter(avaliacao -> Objects.equals(
                        usuarioId, avaliacao.get("usuarioId")))
                .toList();

        Map<String, Object> sugestao = new HashMap<>();
        sugestao.put("totalAvaliacoes", historico.size());

        if (usuarioId != null) {
            sugestao.put("alunoId", usuarioId);
            sugestao.put("usuarioId", usuarioId);
        }

        if (historico.isEmpty()) {
            sugestao.put("disponivel", false);
            sugestao.put("mensagem",
                    "Cadastre uma avaliação física para receber uma sugestão.");
            return sugestao;
        }

        Map<String, Object> atual = historico.get(0);
        double imc = Double.parseDouble((String) atual.get("imc"));
        double variacaoPeso = 0;
        double variacaoPercentual = 0;
        String tendencia = "PRIMEIRA_AVALIACAO";

        if (historico.size() > 1) {
            double pesoAtual = (Double) atual.get("peso");
            double pesoAnterior = (Double) historico.get(1).get("peso");

            variacaoPeso = pesoAtual - pesoAnterior;
            variacaoPercentual = variacaoPeso / pesoAnterior * 100;

            if (variacaoPercentual >= LIMITE_VARIACAO_PERCENTUAL) {
                tendencia = "PESO_EM_ALTA";
            } else if (variacaoPercentual <= -LIMITE_VARIACAO_PERCENTUAL) {
                tendencia = "PESO_EM_QUEDA";
            } else {
                tendencia = "PESO_ESTAVEL";
            }
        }

        String classificacao;
        String foco;
        List<String> grupos;
        String justificativa;

        if (imc < 18.5) {
            classificacao = "Abaixo do peso";
            foco = "Hipertrofia e ganho de força";
            grupos = List.of("Pernas", "Costas", "Peito");
            justificativa = "O IMC está abaixo da faixa de referência: "
                    + "priorize exercícios compostos de força.";

        } else if (imc < 25) {
            classificacao = "Faixa de referência";

            if ("PESO_EM_ALTA".equals(tendencia)) {
                foco = "Condicionamento e resistência muscular";
                grupos = List.of("Corpo inteiro", "Core", "Cardio");
                justificativa = "O peso subiu desde a última avaliação: "
                        + "combine musculação e exercícios aeróbicos.";
            } else if ("PESO_EM_QUEDA".equals(tendencia)) {
                foco = "Preservação e ganho de massa muscular";
                grupos = List.of("Pernas", "Costas", "Peito", "Ombros");
                justificativa = "O peso caiu desde a última avaliação: "
                        + "priorize a musculação com progressão de carga.";
            } else {
                foco = "Hipertrofia equilibrada";
                grupos = List.of("Peito", "Costas", "Pernas", "Ombros",
                        "Braços");
                justificativa = "IMC na faixa de referência: distribua o "
                        + "treino entre os principais grupos musculares.";
            }

        } else {
            classificacao = imc < 30 ? "Sobrepeso" : "Obesidade";

            if ("PESO_EM_QUEDA".equals(tendencia)) {
                foco = "Força e manutenção do condicionamento";
                grupos = List.of("Pernas", "Costas", "Core", "Cardio");
                justificativa = "O peso está em queda: mantenha a rotina, "
                        + "com atenção ao fortalecimento muscular.";
            } else if (imc < 30) {
                foco = "Condicionamento cardiovascular e força geral";
                grupos = List.of("Corpo inteiro", "Core", "Cardio");
                justificativa = "Combine exercícios aeróbicos e musculação "
                        + "para o corpo inteiro.";
            } else {
                foco = "Condicionamento de baixo impacto e fortalecimento";
                grupos = List.of("Core", "Pernas", "Costas",
                        "Cardio de baixo impacto");
                justificativa = "Priorize atividades de baixo impacto nas "
                        + "articulações e progrida gradualmente.";
            }
        }

        sugestao.put("disponivel", true);
        sugestao.put("foco", foco);
        sugestao.put("gruposMusculares", grupos);
        sugestao.put("justificativa", justificativa);
        sugestao.put("tendencia", tendencia);
        sugestao.put("classificacaoImc", classificacao);
        sugestao.put("imcAtual", atual.get("imc"));
        sugestao.put("variacaoPeso", arredondar(variacaoPeso));
        sugestao.put("variacaoPercentual", arredondar(variacaoPercentual));
        sugestao.put("dataAvaliacao", atual.get("data"));
        sugestao.put("aviso",
                "Sugestão automática baseada apenas em peso e altura. O IMC "
                        + "não diferencia músculo de gordura. Valide com um "
                        + "profissional de Educação Física.");

        return sugestao;
    }

    private String normalizarId(Object valor) {
        if (valor == null || valor.toString().isBlank()) {
            return null;
        }

        return valor.toString().trim();
    }

    private double arredondar(double valor) {
        return Math.round(valor * 10) / 10.0;
    }
}