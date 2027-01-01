package ai.chronos;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
class Bounds extends OncePerRequestFilter {
  protected void doFilterInternal(
      HttpServletRequest req, HttpServletResponse res, FilterChain chain)
      throws IOException, ServletException {
    if ("POST".equals(req.getMethod())) {
      if (!"1".equals(req.getHeader("X-Chronos"))) {
        res.sendError(403);
        return;
      }
      if (req.getContentLengthLong() > 8192 || req.getHeader("Transfer-Encoding") != null) {
        res.sendError(413);
        return;
      }
    }
    chain.doFilter(req, res);
  }
}
