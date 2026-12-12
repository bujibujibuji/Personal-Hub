package com.backend;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class AdminUserInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AdminUserInitializer.class);

    private final UserAccountRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final String username;
    private final String password;

    public AdminUserInitializer(UserAccountRepository repository,
                                PasswordEncoder passwordEncoder,
                                @Value("${personal-hub.admin.username}") String username,
                                @Value("${personal-hub.admin.password}") String password) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.username = username;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        String effectiveUsername = username == null || username.isBlank() ? "admin" : username.trim();
        List<UserAccount> existing = repository.findAll();
        if (existing.isEmpty()) {
            if (password == null || password.length() < 8) {
                log.warn("No administrator created. Set PERSONAL_HUB_ADMIN_PASSWORD (at least 8 characters) and restart.");
                return;
            }
            UserAccount account = new UserAccount();
            account.setUsername(effectiveUsername);
            account.setPasswordHash(passwordEncoder.encode(password));
            repository.save(account);
            log.info("Personal Hub administrator '{}' created.", effectiveUsername);
            return;
        }

        // .env 是账号的唯一来源：修改 PERSONAL_HUB_ADMIN_USERNAME / PASSWORD 后重启即生效，
        // 避免“改了 .env 却登录不上”。单用户设计，把已有账号对齐到环境配置。
        // 环境里密码为空或不足 8 位时保留原密码不动。
        UserAccount account = repository.findByUsername(effectiveUsername).orElse(existing.get(0));
        boolean changed = false;
        if (!effectiveUsername.equals(account.getUsername())) {
            account.setUsername(effectiveUsername);
            changed = true;
            log.info("Administrator username aligned to '{}'.", effectiveUsername);
        }
        if (password != null && password.length() >= 8
                && !passwordEncoder.matches(password, account.getPasswordHash())) {
            account.setPasswordHash(passwordEncoder.encode(password));
            changed = true;
            log.info("Administrator password aligned with PERSONAL_HUB_ADMIN_PASSWORD.");
        }
        if (changed) {
            repository.save(account);
        }
    }
}
