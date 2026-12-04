-- 主键与索引修复 (2026-12-05 全量测试发现)
-- 现象: 100 并发 POST /class(带 students) 有 82 条 500, 异常是
--       DeadlockLoserDataAccessException ... TestStudentMapper.updateByPrimaryKeySelective
-- 根因: test_student / test_teacher 没有主键, test_student.clazz_pk 也没有索引.
--       updateByPrimaryKey / selectByPrimaryKey 会退化成全表扫描, InnoDB 在 RR 隔离级别下
--       对扫描到的记录/间隙加锁, 并发事务之间互相等待, 直接死锁.
-- 影响: 不只是并发写, 单条按 pk 更新/删除也是全表扫描, 数据量一大就会明显变慢.
-- 说明: 执行前请先确认 pk 列无 NULL. 本脚本可重复执行(先判索引/主键是否存在).

-- 1. test_student: pk 非空 + 主键 + 按班级查询的索引
ALTER TABLE `test_student` MODIFY COLUMN `pk` char(36) NOT NULL;
ALTER TABLE `test_student` ADD PRIMARY KEY (`pk`) USING BTREE;
ALTER TABLE `test_student` ADD KEY `idx_student_clazz_pk` (`clazz_pk`) USING BTREE;

-- 2. test_teacher: 主键
ALTER TABLE `test_teacher` ADD PRIMARY KEY (`pk`) USING BTREE;

-- 3. 关系表: 多对多按两端查询的索引(主键已有)
ALTER TABLE `r_test_teacher_t_test_clazz` ADD KEY `idx_rel_teacher_pk` (`teacher_pk`) USING BTREE;
ALTER TABLE `r_test_teacher_t_test_clazz` ADD KEY `idx_rel_clazz_pk` (`clazz_pk`) USING BTREE;

-- 3.1 关系表的唯一约束: 并发挂载同一对目标时, 应用层是"先查后插", 没有唯一索引会插出重复关系行
--     (实测 50 并发挂载同一老师 -> 3 条重复). 加唯一索引后, 重复插入由代码当作幂等成功.
--     其他多对多关系表也应按同样方式建唯一索引: (主表外键, 目标外键)
ALTER TABLE `r_test_teacher_t_test_clazz` ADD UNIQUE KEY `uk_rel_teacher_clazz` (`teacher_pk`, `clazz_pk`) USING BTREE;

-- 4. test_clazz: 按班主任/更新时间查询的索引(可选, 数据量上来了很有用)
ALTER TABLE `test_clazz` ADD KEY `idx_clazz_adviser_pk` (`adviser_pk`) USING BTREE;
ALTER TABLE `test_clazz` ADD KEY `idx_clazz_updated` (`updated`) USING BTREE;