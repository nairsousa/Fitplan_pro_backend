package fitplan_pro_backend;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/auth")
@CrossOrigin(origins = "*")
public class AuthController {

    private static final List<Map<String, Object>> usuariosDB =
            new ArrayList<>();

    // Sessões ativas em memória: token -> sessão
    private static final Map<String, Sessao> sessoes =
            new ConcurrentHashMap<>();

    private static final SecureRandom random = new SecureRandom();

    private static final int ITERACOES_HASH = 120_000;

    private record Sessao(String usuarioId, Instant expiraEm) {
    }

    private final long validadeTokenMinutos;

    public AuthController(
            @Value("${fitplan.admin.email:admin@fitplan.com}") String adminEmail,
            @Value("${fitplan.admin.senha:12345678}") String adminSenha,
            @Value("${fitplan.auth.token-validade-minutos:480}")
            long validadeTokenMinutos) {

        this.validadeTokenMinutos = validadeTokenMinutos;
        criarAdministrador(adminEmail, adminSenha);
    }

    @PostMapping("/cadastro")
    public ResponseEntity<Map<String, Object>> cadastro(
            @RequestBody Map<String, String> dados) {

        Map<String, Object> response = new HashMap<>();

        if (dados == null) {
            response.put("error", "Dados não informados");
            return ResponseEntity.badRequest().body(response);
        }

        String nome = dados.get("nome");
        String email = dados.get("email");
        String senha = dados.get("senha");

        if (nome == null || nome.isBlank()
                || email == null || email.isBlank()
                || senha == null || senha.isBlank()) {

            response.put(
                    "error",
                    "Preencha todos os campos obrigatórios"
            );

            return ResponseEntity.badRequest().body(response);
        }

        email = email.trim();

        synchronized (usuariosDB) {

            for (Map<String, Object> usuario : usuariosDB) {
                if (email.equalsIgnoreCase(
                        (String) usuario.get("email"))) {

                    response.put(
                            "error",
                            "Este e-mail já está cadastrado"
                    );

                    return ResponseEntity
                            .status(HttpStatus.CONFLICT)
                            .body(response);
                }
            }

            Map<String, Object> novoUsuario = new HashMap<>();

            novoUsuario.put("id", UUID.randomUUID().toString());
            novoUsuario.put("nome", nome);
            novoUsuario.put("email", email);
            novoUsuario.put("telefone", dados.get("telefone"));
            novoUsuario.put("funcao", "Aluno");
            novoUsuario.put("status", "Ativo");
            novoUsuario.put("senha", gerarHash(senha));

            usuariosDB.add(novoUsuario);

            response.put(
                    "message",
                    "Aluno cadastrado com sucesso!"
            );

            response.put("usuario", semSenha(novoUsuario));

            return ResponseEntity
                    .status(HttpStatus.CREATED)
                    .body(response);
        }
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(
            @RequestBody Map<String, String> dados) {

        Map<String, Object> response = new HashMap<>();

        if (dados == null) {
            response.put("error", "Informe e-mail e senha");
            return ResponseEntity.badRequest().body(response);
        }

        String email = dados.get("email");
        String senha = dados.get("senha");

        if (email == null || email.isBlank()
                || senha == null || senha.isBlank()) {

            response.put("error", "Informe e-mail e senha");

            return ResponseEntity.badRequest().body(response);
        }

        email = email.trim();

        synchronized (usuariosDB) {

            for (Map<String, Object> usuario : usuariosDB) {

                String emailCadastrado =
                        (String) usuario.get("email");

                String senhaCadastrada =
                        (String) usuario.get("senha");

                if (email.equalsIgnoreCase(emailCadastrado)
                        && senhaConfere(senha, senhaCadastrada)) {

                    if (!"Ativo".equalsIgnoreCase(
                            String.valueOf(usuario.get("status")))) {

                        response.put("error", "Este usuário está inativo");

                        return ResponseEntity
                                .status(HttpStatus.FORBIDDEN)
                                .body(response);
                    }

                    removerSessoesExpiradas();

                    String token = gerarToken();
                    Instant expiraEm = Instant.now()
                            .plusSeconds(validadeTokenMinutos * 60);

                    sessoes.put(token, new Sessao(
                            String.valueOf(usuario.get("id")), expiraEm
                    ));

                    response.put(
                            "message",
                            "Login realizado com sucesso"
                    );

                    response.put("token", token);
                    response.put("expiraEm", expiraEm.toString());
                    response.put("usuario", semSenha(usuario));

                    return ResponseEntity.ok(response);
                }
            }
        }

        response.put("error", "E-mail ou senha inválidos");

        return ResponseEntity
                .status(HttpStatus.UNAUTHORIZED)
                .body(response);
    }

    // Retorna o usuário dono do token (valida a sessão)
    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> usuarioAtual(
            @RequestHeader(value = "Authorization", required = false)
            String authorization) {

        Map<String, Object> response = new HashMap<>();
        Map<String, Object> usuario = buscarUsuarioPorToken(
                extrairToken(authorization)
        );

        if (usuario == null) {
            response.put("error", "Sessão inválida ou expirada");

            return ResponseEntity
                    .status(HttpStatus.UNAUTHORIZED)
                    .body(response);
        }

        response.put("usuario", usuario);

        return ResponseEntity.ok(response);
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, Object>> logout(
            @RequestHeader(value = "Authorization", required = false)
            String authorization) {

        String token = extrairToken(authorization);

        if (token != null) {
            sessoes.remove(token);
        }

        Map<String, Object> response = new HashMap<>();
        response.put("message", "Logout realizado com sucesso");

        return ResponseEntity.ok(response);
    }

    public static List<Map<String, Object>> getUsuariosDB() {
        synchronized (usuariosDB) {
            return new ArrayList<>(usuariosDB);
        }
    }

    // Lista os usuários sem o campo "senha"
    public static List<Map<String, Object>> listarUsuariosPublicos() {
        synchronized (usuariosDB) {
            List<Map<String, Object>> copia = new ArrayList<>();

            for (Map<String, Object> usuario : usuariosDB) {
                copia.add(semSenha(usuario));
            }

            return copia;
        }
    }

    // Remove o usuário da lista original e encerra as sessões dele
    public static boolean removerUsuario(String id) {
        synchronized (usuariosDB) {
            boolean removido = usuariosDB.removeIf(usuario ->
                    id.equals(String.valueOf(usuario.get("id")))
            );

            if (removido) {
                sessoes.values().removeIf(
                        sessao -> id.equals(sessao.usuarioId())
                );
            }

            return removido;
        }
    }

    // Extrai o token do cabeçalho "Authorization: Bearer <token>"
    public static String extrairToken(String authorization) {
        if (authorization == null
                || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }

        String token = authorization.substring(7).trim();

        return token.isEmpty() ? null : token;
    }

    // Retorna o usuário (sem senha) de um token válido, ou null
    public static Map<String, Object> buscarUsuarioPorToken(String token) {
        if (token == null) {
            return null;
        }

        Sessao sessao = sessoes.get(token);

        if (sessao == null) {
            return null;
        }

        if (!sessao.expiraEm().isAfter(Instant.now())) {
            sessoes.remove(token);
            return null;
        }

        synchronized (usuariosDB) {
            for (Map<String, Object> usuario : usuariosDB) {
                if (sessao.usuarioId().equals(
                        String.valueOf(usuario.get("id")))
                        && "Ativo".equalsIgnoreCase(
                                String.valueOf(usuario.get("status")))) {

                    return semSenha(usuario);
                }
            }
        }

        return null;
    }

    private static void criarAdministrador(String email, String senha) {
        synchronized (usuariosDB) {
            boolean existe = usuariosDB.stream().anyMatch(usuario ->
                    email.equalsIgnoreCase((String) usuario.get("email"))
            );

            if (existe) {
                return;
            }

            Map<String, Object> admin = new HashMap<>();

            admin.put("id", UUID.randomUUID().toString());
            admin.put("nome", "Administrador FitPlan");
            admin.put("email", email);
            admin.put("telefone", null);
            admin.put("funcao", "Administrador");
            admin.put("status", "Ativo");
            admin.put("senha", gerarHash(senha));

            usuariosDB.add(admin);
        }
    }

    private static Map<String, Object> semSenha(Map<String, Object> usuario) {
        Map<String, Object> publico = new HashMap<>(usuario);
        publico.remove("senha");
        return publico;
    }

    private static void removerSessoesExpiradas() {
        Instant agora = Instant.now();
        sessoes.values().removeIf(
                sessao -> !sessao.expiraEm().isAfter(agora)
        );
    }

    private static String gerarToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    // Formato armazenado: salt:hash
    private static String gerarHash(String senha) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);

        Base64.Encoder encoder = Base64.getEncoder();

        return encoder.encodeToString(salt) + ":"
                + encoder.encodeToString(calcularHash(senha, salt));
    }

    private static boolean senhaConfere(String senha, String armazenado) {
        String[] partes = armazenado.split(":");
        Base64.Decoder decoder = Base64.getDecoder();

        return MessageDigest.isEqual(
                decoder.decode(partes[1]),
                calcularHash(senha, decoder.decode(partes[0]))
        );
    }

    private static byte[] calcularHash(String senha, byte[] salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(
                    senha.toCharArray(), salt, ITERACOES_HASH, 256
            );

            return SecretKeyFactory
                    .getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec)
                    .getEncoded();

        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(
                    "Não foi possível processar a senha", e
            );
        }
    }
}