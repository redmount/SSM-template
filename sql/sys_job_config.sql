-- ----------------------------
-- 定时任务配置表（对应实体 com.redmount.template.system.model.SysJobConfig）
-- 说明：当前 AbstractJob 尚未从该表读取配置，属预留结构；
--       建表后 SysJobConfigMapper 的 CRUD 才能正常使用
-- ----------------------------
CREATE TABLE IF NOT EXISTS `sys_job_config` (
  `pk` char(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `name` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '任务配置名称',
  `created` datetime DEFAULT NULL,
  `updated` datetime DEFAULT NULL,
  PRIMARY KEY (`pk`) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci ROW_FORMAT=DYNAMIC COMMENT='定时任务配置表';
