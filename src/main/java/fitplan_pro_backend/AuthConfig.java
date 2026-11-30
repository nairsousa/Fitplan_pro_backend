 package fitplan_pro_backend;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;
import java.util.Map;

// Exige token nas rotas /api/** quando fitplan.auth.obrigatoria=true
@Configuration
public class AuthConfig implements WebMvcConfigurer, HandlerInterceptor {

    private final boolean autenticacaoObrigatoria;

    public AuthConfig(
            @Value("${fitplan.auth.obrigatoria:false}")
            boolean autenticacaoObrigatoria) {

        this.autenticacaoObrigatoria = autenticacaoObrigatoria;
    }

    // CORS de todas as rotas da API, inclusive o preflight (OPTIONS)
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins("*")
                .allowedMethods(
                        "GET", "HEAD", "POST", "PUT", "DELETE", "OPTIONS"
                )
                .allowedHeaders("Authorization", "Content-Type")
                .maxAge(3600);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this)
                .addPathPatterns("/api/**")
                .excludePathPatterns(
                        "/api/auth/login",
                        "/api/auth/cadastro",
                        "/api/auth/logout"
                );
    }

    @Override
    public boolean preHandle(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler) throws IOException {

        // Requisições OPTIONS (preflight do CORS) não enviam token
        if (!autenticacaoObrigatoria
                || "OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }

        Map<String, Object> usuario = AuthController.buscarUsuarioPorToken(
                AuthController.extrairToken(
                        request.getHeader("Authorization")
                )
        );

        if (usuario == null) {
            return recusar(response, 401, "Sessão inválida ou expirada");
        }

        // Gestão de usuários é exclusiva do Administrador
        if (handler instanceof HandlerMethod metodo
                && UsuariosController.class.isAssignableFrom(
                        metodo.getBeanType())
                && !"Administrador".equals(usuario.get("funcao"))) {

            return recusar(response, 403, "Acesso restrito ao administrador");
        }

        return true;
    }

    private boolean recusar(
            HttpServletResponse response,
            int status,
            String mensagem) throws IOException {

        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"error\":\"" + mensagem + "\"}");

        return false;
    }
}