package com.monitor.server.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.monitor.server.entity.ApmAgentConfig;
import com.monitor.server.entity.ApmUser;
import com.monitor.server.repository.ApmAgentConfigRepo;
import com.monitor.server.repository.ApmUserRepo;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AuthServiceTokenTest {

    @Test
    void signedTokenSurvivesSimulatedRestartViaSharedDbSecret() {
        Map<String, String> dbSettings = new ConcurrentHashMap<>();
        ApmAgentConfigRepo configRepo = mockConfigRepo(dbSettings);
        ApmUserRepo userRepo = mock(ApmUserRepo.class);
        PasswordService pwdSvc = new PasswordService();

        ApmUser admin = new ApmUser();
        admin.setId(1L);
        admin.setUsername("admin");
        admin.setPasswordHash(pwdSvc.hashPassword("admin123"));
        admin.setRole("ADMIN");
        admin.setStatus(1);
        when(userRepo.selectOne(any())).thenReturn(admin);

        // 1. 重启前实例登录
        AuthService beforeRestart = new AuthService(new ObjectMapper(), userRepo, pwdSvc);
        ReflectionTestUtils.setField(beforeRestart, "agentConfigRepo", configRepo);
        beforeRestart.getAuthConfig().setEnabled(true);
        String token = beforeRestart.login("admin", "admin123");

        assertNotNull(token);
        assertTrue(token.startsWith("lp1."));
        assertTrue(beforeRestart.validateToken(token));
        assertFalse(dbSettings.get("auth_token_signing_secret").isBlank());

        // 2. 模拟进程重启：全新 AuthService 实例（内存 Map 全空），仅共享数据库密钥
        AuthService afterRestart = new AuthService(new ObjectMapper(), userRepo, pwdSvc);
        ReflectionTestUtils.setField(afterRestart, "agentConfigRepo", configRepo);
        afterRestart.getAuthConfig().setEnabled(true);

        assertTrue(afterRestart.validateToken(token));
        assertEquals("ADMIN", afterRestart.getRole(token));
        assertEquals("admin", afterRestart.getUsername(token));

        // 3. 篡改 Token 应被拒绝
        String tampered = token.substring(0, token.length() - 2) + "xx";
        assertFalse(afterRestart.validateToken(tampered));

        // 4. 主动登出后应失效
        afterRestart.logout(token);
        assertFalse(afterRestart.validateToken(token));
    }

    @SuppressWarnings("unchecked")
    private ApmAgentConfigRepo mockConfigRepo(Map<String, String> store) {
        ApmAgentConfigRepo repo = mock(ApmAgentConfigRepo.class);
        when(repo.selectOne(any(Wrapper.class))).thenAnswer(inv -> {
            // 测试中按 key 顺序或直接返回已保存的密钥记录
            String secret = store.get("auth_token_signing_secret");
            if (secret == null) return null;
            ApmAgentConfig cfg = new ApmAgentConfig();
            cfg.setId(1L);
            cfg.setAppName("*");
            cfg.setConfigKey("auth_token_signing_secret");
            cfg.setConfigValue(secret);
            return cfg;
        });
        when(repo.insert(any(ApmAgentConfig.class))).thenAnswer(inv -> {
            ApmAgentConfig cfg = inv.getArgument(0);
            store.put(cfg.getConfigKey(), cfg.getConfigValue());
            return 1;
        });
        when(repo.updateById(any(ApmAgentConfig.class))).thenAnswer(inv -> {
            ApmAgentConfig cfg = inv.getArgument(0);
            store.put(cfg.getConfigKey(), cfg.getConfigValue());
            return 1;
        });
        return repo;
    }
}
