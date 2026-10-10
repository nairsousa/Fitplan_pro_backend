
package fitplan_pro_backend;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

@RestController
@RequestMapping("/api/planilhas")
@CrossOrigin(origins = "*")
public class PlanilhasController {

    private static final List<Map<String, Object>> planilhasDB =
            new ArrayList<>();

    private static final AtomicLong contadorId = new AtomicLong(2);

    static {
        Map<String, Object> p1 = new HashMap<>();
        p1.put("id", 1L);
        p1.put("titulo", "Treino A - Hipertrofia");
        p1.put("foco", "Peito e Tríceps");
        p1.put("nivel", "Intermediário");
        p1.put("genero", "Todos");
        p1.put("exercicios", 4);

        Map<String, Object> p2 = new HashMap<>();
        p2.put("id", 2L);
        p2.put("titulo", "Treino B - Membros Inferiores");
        p2.put("foco", "Quadríceps e Glúteos");
        p2.put("nivel", "Iniciante");
        p2.put("genero", "Feminino");
        p2.put("exercicios", 5);

        planilhasDB.add(p1);
        planilhasDB.add(p2);
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> listar() {
        synchronized (planilhasDB) {
            List<Map<String, Object>> copia = new ArrayList<>();

            for (Map<String, Object> planilha : planilhasDB) {
                copia.add(new HashMap<>(planilha));
            }

            return ResponseEntity.ok(copia);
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

        Map<String, Object> nova = new HashMap<>();
        nova.put("id", contadorId.incrementAndGet());
        nova.put("titulo", dados.get("titulo"));
        nova.put("foco", dados.get("foco"));
        nova.put("nivel", valorOuPadrao(dados.get("nivel"), "Iniciante"));
        nova.put("genero", valorOuPadrao(dados.get("genero"), "Todos"));
        nova.put("exercicios", numeroOuZero(dados.get("exercicios")));

        synchronized (planilhasDB) {
            planilhasDB.add(nova);
        }

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new HashMap<>(nova));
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

        synchronized (planilhasDB) {
            for (Map<String, Object> planilha : planilhasDB) {
                if (id.equals(((Number) planilha.get("id")).longValue())) {
                    planilha.put("titulo", dados.get("titulo"));
                    planilha.put("foco", dados.get("foco"));
                    planilha.put("nivel",
                            valorOuPadrao(dados.get("nivel"), "Iniciante"));
                    planilha.put("genero",
                            valorOuPadrao(dados.get("genero"), "Todos"));
                    planilha.put("exercicios",
                            numeroOuZero(dados.get("exercicios")));

                    return ResponseEntity.ok(new HashMap<>(planilha));
                }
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
        }

        return ResponseEntity.noContent().build();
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
