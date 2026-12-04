-- ---------------------------------------------------------------------------
-- 修复 test_clazz_info 的主键/外键列宽与全库不一致的问题
--
-- 背景: 框架生成的业务主键是带连字符的 36 位 UUID(UUID.randomUUID().toString()),
-- 其他所有表的主键都是 CHAR(36), 只有 test_clazz_info 是 VARCHAR(32)。
-- 后果: 通过关系接口往这张表插数据(如 POST /class/{pk}/info)时,
--       MySQL 严格模式下直接 Data too long for column 'pk' -> 500001, 一对一挂载永远失败。
--
-- 结论(写进 README): 业务表的 pk / 外键列一律 CHAR(36), 不要用 VARCHAR(32) 存 UUID。
-- ---------------------------------------------------------------------------

ALTER TABLE `test_clazz_info`
    MODIFY COLUMN `pk` CHAR(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '主键',
    MODIFY COLUMN `clazz_pk` CHAR(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '班级主键';

-- 一对一附表: 一个班级只应有一行扩展信息。clazz_pk 可空(解除关系后为 NULL), 唯一索引允许多个 NULL。
ALTER TABLE `test_clazz_info`
    ADD UNIQUE KEY `uk_test_clazz_info_clazz_pk` (`clazz_pk`) USING BTREE;