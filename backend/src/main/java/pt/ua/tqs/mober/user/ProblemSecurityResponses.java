package pt.ua.tqs.mober.user;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * Os 401 e 403 dos filtros de segurança acontecem antes dos controladores e saíam sem corpo.
 * Os handlers do Spring tratam do estado e do cabeçalho WWW-Authenticate; aqui junta-se o mesmo
 * {@code application/problem+json} que o resto da API devolve.
 */
final class ProblemSecurityResponses {

	private ProblemSecurityResponses() {
	}

	static AuthenticationEntryPoint authenticationEntryPoint() {
		var bearer = new BearerTokenAuthenticationEntryPoint();
		return (request, response, exception) -> {
			bearer.commence(request, response, exception);
			write(request, response, HttpStatus.UNAUTHORIZED, "Sem token, ou token inválido ou expirado.");
		};
	}

	static AccessDeniedHandler accessDeniedHandler() {
		var bearer = new BearerTokenAccessDeniedHandler();
		return (request, response, exception) -> {
			bearer.handle(request, response, exception);
			write(request, response, HttpStatus.FORBIDDEN, "O perfil da conta não tem acesso a esta operação.");
		};
	}

	private static void write(HttpServletRequest request, HttpServletResponse response, HttpStatus status,
			String detail) throws IOException {
		response.setStatus(status.value());
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.setContentType("application/problem+json");
		response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + status.getReasonPhrase()
				+ "\",\"status\":" + status.value() + ",\"detail\":\"" + detail
				+ "\",\"instance\":\"" + json(request.getRequestURI()) + "\"}");
	}

	/** O caminho vem do pedido: escapa o que podia fechar a string JSON. */
	private static String json(String value) {
		StringBuilder out = new StringBuilder(value.length());
		for (char c : value.toCharArray()) {
			switch (c) {
				case '"' -> out.append("\\\"");
				case '\\' -> out.append("\\\\");
				default -> {
					if (c < 0x20) {
						out.append(String.format("\\u%04x", (int) c));
					} else {
						out.append(c);
					}
				}
			}
		}
		return out.toString();
	}
}
