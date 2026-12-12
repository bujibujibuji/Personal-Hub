package com.backend;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.CookieClearingLogoutHandler;
import org.springframework.security.web.authentication.rememberme.AbstractRememberMeServices;
import org.springframework.security.web.authentication.rememberme.TokenBasedRememberMeServices;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

@Configuration
public class SecurityConfig {
    // “记住我”Cookie 名称；新版 Spring Security 登出时不会自动清理，需显式加入清除列表。
    private static final String REMEMBER_ME_COOKIE = AbstractRememberMeServices.SPRING_SECURITY_REMEMBER_ME_COOKIE_KEY;

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    UserDetailsService userDetailsService(UserAccountRepository repository) {
        return username -> repository.findByUsername(username)
                .map(account -> User.withUsername(account.getUsername())
                        .password(account.getPasswordHash())
                        .roles("OWNER")
                        .build())
                .orElseThrow(() -> new org.springframework.security.core.userdetails.UsernameNotFoundException("用户不存在"));
    }

    // “记住我”服务：登录成功后签发一个长效 Cookie，服务器会话（默认 30 分钟闲置）
    // 过期后，凭它自动重新认证，App 不必每次打开都重新登录。
    // 令牌签名包含密码散列，因此修改密码后旧 Cookie 自动失效；有效期默认 30 天，
    // 使用中每次自动续登都会滚动刷新（超过一半有效期后换发新 Cookie）。
    @Bean
    TokenBasedRememberMeServices rememberMeServices(
            @Value("${personal-hub.remember-me.key:personal-hub-remember-me}") String key,
            @Value("${personal-hub.remember-me.days:30}") long days,
            UserDetailsService userDetailsService) {
        TokenBasedRememberMeServices services = new TokenBasedRememberMeServices(key, userDetailsService);
        services.setTokenValiditySeconds((int) days * 24 * 3600);
        // 登录时不询问“是否记住我”，一律记住，符合 App“登录一次就够了”的预期。
        services.setAlwaysRemember(true);
        return services;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, TokenBasedRememberMeServices rememberMeServices) throws Exception {
        CookieCsrfTokenRepository csrfRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        http
                .csrf(csrf -> csrf.csrfTokenRepository(csrfRepository))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/api/auth/csrf", "/api/auth/status", "/api/auth/login").permitAll()
                        // App 端原生图片组件不带会话 Cookie，图片 GET 依赖随机 UUID 文件名保证不可枚举；
                        // 附件（/api/files/**）仍需要登录才能访问。
                        .requestMatchers(HttpMethod.GET, "/api/images/*").permitAll()
                        // 日常（朋友圈）的短视频/实况小视频同理：UUID 文件名不可枚举，上传仍需登录。
                        .requestMatchers(HttpMethod.GET, "/api/moments/media/*").permitAll()
                        // App 热更新：版本号与 wgt 包只含应用自身代码，没有用户数据，允许未登录下载。
                        .requestMatchers(HttpMethod.GET, "/api/app/**").permitAll()
                        .anyRequest().authenticated())
                .formLogin(form -> form
                        .loginProcessingUrl("/api/auth/login")
                        .successHandler((request, response, authentication) -> response.setStatus(HttpStatus.NO_CONTENT.value()))
                        .failureHandler((request, response, exception) -> response.sendError(HttpServletResponse.SC_UNAUTHORIZED))
                        .permitAll())
                // 会话过期后凭“记住我”Cookie 自动续登，无需跳回登录页。
                .rememberMe(remember -> remember.rememberMeServices(rememberMeServices))
                .logout(logout -> logout
                        .logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler((request, response, authentication) -> response.setStatus(HttpStatus.NO_CONTENT.value()))
                        // 主动退出时连同“记住我”Cookie 一起清除。
                        .addLogoutHandler(new CookieClearingLogoutHandler(REMEMBER_ME_COOKIE)))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, exception) -> response.sendError(HttpServletResponse.SC_UNAUTHORIZED))
                        .accessDeniedHandler((request, response, exception) -> response.sendError(HttpServletResponse.SC_FORBIDDEN)));
        return http.build();
    }
}
