package com.redmount.template.util;

import com.redmount.template.core.ProjectConstant;
import com.redmount.template.core.exception.AuthorizationException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.lang.reflect.Field;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Token    生成/验证工具
 * <p>
 * 基于 jjwt 0.13，废弃了 0.9.x 的 {@code setSigningKey(String)} / {@code parseClaimsJws} 等旧 API：
 * 密钥统一由配置中的明文经 SHA-256 派生为 256bit 的 SecretKey，避免弱密钥告警与算法混淆攻击。
 * <p>
 * author:  朱峰
 * date:    2019年1月28日
 */
@Component
public class JwtUtil {

    private static String key;

    /**
     * 由配置的明文密钥派生出的签名密钥
     */
    private static SecretKey signingKey;

    private static Long expireTime;

    @Value("${token.key}")
    public void setKey(String key) {
        JwtUtil.key = key;
        JwtUtil.signingKey = null;
    }

    @Value("${token.expireTime}")
    public void setExpireTime(Long expireTime) {
        JwtUtil.expireTime = expireTime;
    }

    private static SecretKey getSigningKey() {
        if (signingKey == null) {
            if (StringUtils.isBlank(key)) {
                throw new IllegalStateException("未配置 token.key，无法签发/校验 token");
            }
            // HS256 要求密钥不短于 256bit，这里用 SHA-256 派生，短配置也能安全使用
            signingKey = Keys.hmacShaKeyFor(DigestUtils.sha256(key));
        }
        return signingKey;
    }

    private static JwtParser getParser() {
        return Jwts.parser()
                .verifyWith(getSigningKey())
                .build();
    }

    private static Long getExpireTime() {
        return expireTime;
    }

    /**
     * 用户登录成功后生成Jwt
     * 使用Hs256算法
     *
     * @return 加密后的JWT文本
     */
    public static String createJWT(Object user) {
        //生成JWT的时间
        long nowMillis = System.currentTimeMillis();
        Date now = new Date(nowMillis);

        //创建payload的私有声明（根据特定的业务需要添加，如果要拿这个做验证，一般是需要和jwt的接收方提前沟通好验证方式的）
        Map<String, Object> claims = new HashMap<>();
        Object value;
        for (Field field : Objects.requireNonNull(ReflectUtil.getFieldList(user.getClass()))) {
            field.setAccessible(true);
            value = ReflectUtil.getFieldValue(user, field.getName());
            if (value != null) {
                claims.put(field.getName(), value);
            }
        }

        //生成签发人
        String subject = ProjectConstant.PROJECT_NAME;

        //下面就是在为payload添加各种标准声明和私有声明了
        JwtBuilder builder = Jwts.builder()
                //如果有私有声明，一定要先设置这个自己创建的私有的声明，这个是给builder的claim赋值，一旦写在标准的声明赋值之后，就是覆盖了那些标准的声明的
                .claims(claims)
                //设置jti(JWT ID)：是JWT的唯一标识，根据业务需要，这个可以设置为一个不重复的值，主要用来作为一次性token,从而回避重放攻击。
                .id(UUID.randomUUID().toString())
                //iat: jwt的签发时间
                .issuedAt(now)
                //代表这个JWT的主体，即它的所有人，这是一个JSON格式的字符串，可以存放什么userid，roldid之类的，作为什么用户的唯一标志。
                .subject(subject)
                //设置签名使用的签名算法和签名使用的秘钥
                .signWith(getSigningKey());
        if (getExpireTime() != null && getExpireTime() >= 0) {
            long expMillis = nowMillis + getExpireTime();
            Date exp = new Date(expMillis);
            //设置过期时间
            builder.expiration(exp);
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
        return getParser().parseSignedClaims(token).getPayload();
    }


    /**
     * 校验token
     * 在这里可以使用官方的校验，我这里校验的是token中携带的密码于数据库一致的话就校验通过
     *
     * @param token token密文
     * @return 此token是否合法
     */
    public static Boolean isVerify(String token) {
        if (StringUtils.isBlank(token)) {
            return false;
        }
        try {
            Claims claims = getParser().parseSignedClaims(token).getPayload();
            claims.getSubject();
        } catch (ExpiredJwtException ex) {
            ex.printStackTrace();
            throw new AuthorizationException("身份信息过期");
        } catch (Exception ex) {
            ex.printStackTrace();
            throw new AuthorizationException("身份验证失败");
        }
        return true;
    }

    public static Object getUserByToken(String token, Class userClass) {
        if (StringUtils.isBlank(token)) {
            throw new AuthorizationException("身份信息缺失");
        }
        Object user = null;
        try {
            user = userClass.getDeclaredConstructor().newInstance();
            Claims claims = getParser().parseSignedClaims(token).getPayload();
            for (Field field : ReflectUtil.getFieldList(userClass)) {
                field.setAccessible(true);
                if (claims.containsKey(field.getName())) {
                    ReflectUtil.setFieldValue(user, field.getName(), claims.get(field.getName()));
                }
            }
        } catch (ReflectiveOperationException e) {
            e.printStackTrace();
            throw new AuthorizationException("身份验证失败");
        }
        return user;
    }
}