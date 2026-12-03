package com.redmount.template.util;

import com.redmount.template.core.ProjectConstant;
import com.redmount.template.core.exception.AuthorizationException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Token    生成/验证工具
 * <p>
 * 已迁移至 jjwt 0.13: 签名算法改用 {@code Jwts.SIG.HS256}, 解析改用 {@code parser().verifyWith(..).build()}.
 * 由于 HS256 要求密钥不少于 256 位, 而配置中的 token.key 可能是短串, 这里统一做 SHA-256 派生后再使用.
 *
 * @author 朱峰
 * @date 2019年1月28日
 */
@Component
public class JwtUtil {

    private static String key;

    @Value("${token.key}")
    public void setKey(String key) {
        JwtUtil.key = key;
    }

    private static String getKey() {
        return key;
    }

    private static Long expireTime;

    @Value("${token.expireTime}")
    public void setExpireTime(Long expireTime) {
        JwtUtil.expireTime = expireTime;
    }

    private static Long getExpireTime() {
        return expireTime;
    }

    /**
     * 由配置的 token.key 派生 HS256 可用的密钥.
     *
     * @return 256 位密钥
     */
    private static SecretKey getSecretKey() {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(Objects.requireNonNull(getKey(), "token.key 未配置").getBytes(StandardCharsets.UTF_8));
            return Keys.hmacShaKeyFor(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 JDK 不支持 SHA-256", e);
        }
    }

    /**
     * 用户登录成功后生成Jwt
     *
     * @param user 用户对象
     * @return 加密后的JWT文本
     */
    public static String createJWT(Object user) {
        long nowMillis = System.currentTimeMillis();
        Date now = new Date(nowMillis);

        // 创建 payload 的私有声明
        Map<String, Object> claims = new HashMap<>();
        Object value;
        for (Field field : Objects.requireNonNull(ReflectUtil.getFieldList(user.getClass()))) {
            field.setAccessible(true);
            value = ReflectUtil.getFieldValue(user, field.getName());
            if (value != null) {
                claims.put(field.getName(), value);
            }
        }

        var builder = Jwts.builder()
                .claims(claims)
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .subject(ProjectConstant.PROJECT_NAME)
                .signWith(getSecretKey(), Jwts.SIG.HS256);

        if (getExpireTime() != null && getExpireTime() >= 0) {
            builder.expiration(new Date(nowMillis + getExpireTime()));
        }
        return builder.compact();
    }

    /**
     * Token的解密
     *
     * @param token 加密后的token
     * @return 解密后的用户信息
     */
    public static Claims parseJWT(String token) {
        return Jwts.parser()
                .verifyWith(getSecretKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    /**
     * 校验token
     *
     * @param token token密文
     * @return 此token是否合法
     */
    public static Boolean isVerify(String token) {
        if (StringUtils.isBlank(token)) {
            return false;
        }
        try {
            Claims claims = parseJWT(token);
            claims.getSubject();
        } catch (ExpiredJwtException ex) {
            throw new AuthorizationException("身份信息过期");
        } catch (Exception ex) {
            throw new AuthorizationException("身份验证失败");
        }
        return true;
    }

    public static Object getUserByToken(String token, Class userClass) {
        if (StringUtils.isBlank(token)) {
            throw new AuthorizationException("身份信息缺失");
        }
        Object user;
        try {
            user = userClass.getDeclaredConstructor().newInstance();
            Claims claims = parseJWT(token);
            for (Field field : ReflectUtil.getFieldList(userClass)) {
                field.setAccessible(true);
                if (claims.containsKey(field.getName())) {
                    ReflectUtil.setFieldValue(user, field.getName(), claims.get(field.getName()));
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new AuthorizationException("身份验证失败");
        }
        return user;
    }
}