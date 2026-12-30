-- 已有数据库升级脚本（可重复执行）：会话用户表增加按用户清空会话时间
USE `zchat`;

SET @sql = (
  SELECT IF(
    COUNT(*) = 0,
    'ALTER TABLE `chat_session_user` ADD COLUMN `clear_time` bigint NOT NULL DEFAULT ''0'' COMMENT ''用户清空会话时间(0表示未清空)''',
    'SELECT 1'
  )
  FROM information_schema.columns
  WHERE table_schema = DATABASE()
    AND table_name = 'chat_session_user'
    AND column_name = 'clear_time'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
