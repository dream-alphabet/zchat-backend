-- 已有数据库升级脚本（可重复执行）：仅正常状态的群占用群名，已解散群名可以重新使用
USE `zchat`;

-- 仅在存在旧唯一索引时删除
SET @sql = (
  SELECT IF(COUNT(*) > 0,
    'ALTER TABLE `group_info` DROP INDEX `uk_group_name`',
    'SELECT 1')
  FROM information_schema.statistics
  WHERE table_schema = DATABASE()
    AND table_name = 'group_info'
    AND index_name = 'uk_group_name'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 仅在缺少生成列时添加
SET @sql = (
  SELECT IF(COUNT(*) = 0,
    'ALTER TABLE `group_info` ADD COLUMN `active_group_name` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci GENERATED ALWAYS AS (if((`status` = 0),`group_name`,NULL)) STORED COMMENT ''仅正常群有值，用于正常群名唯一、已解散群不占用群名''',
    'SELECT 1')
  FROM information_schema.columns
  WHERE table_schema = DATABASE()
    AND table_name = 'group_info'
    AND column_name = 'active_group_name'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 仅在缺少新唯一索引时添加
SET @sql = (
  SELECT IF(COUNT(*) = 0,
    'ALTER TABLE `group_info` ADD UNIQUE KEY `uk_active_group_name` (`active_group_name`)',
    'SELECT 1')
  FROM information_schema.statistics
  WHERE table_schema = DATABASE()
    AND table_name = 'group_info'
    AND index_name = 'uk_active_group_name'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
