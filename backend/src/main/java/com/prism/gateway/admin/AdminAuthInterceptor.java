package com.prism.gateway.admin;

import com.prism.gateway.common.Hashing;
import com.prism.gateway.config.PrismProperties;
import com.prism.gateway.error.PrismException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/** Admin plane auth: X-Admin-Token must equal ADMIN_TOKEN (constant-time compare). */
@Component
public class AdminAuthInterceptor implements HandlerInterceptor {
  private final PrismProperties props;

  public AdminAuthInterceptor(PrismProperties props) {
    this.props = props;
  }

  @Override
  public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
    if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
      return true;
    }
    if (!Hashing.secureEquals(request.getHeader("X-Admin-Token"), props.adminToken())) {
      throw PrismException.adminAuth();
    }
    return true;
  }
}
