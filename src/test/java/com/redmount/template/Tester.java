package com.redmount.template;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

/**
 * 单元测试继承该类即可。
 * <p>
 * Spring Boot 4 默认只支持 JUnit 5(Jupiter)，原 JUnit 4 的 @RunWith(SpringRunner.class) 已移除，
 * 这里改用 JUnit 5 的 @SpringBootTest；@Transactional 标注的测试默认回滚。
 */
@SpringBootTest(classes = Application.class)
@Transactional
public abstract class Tester {
}