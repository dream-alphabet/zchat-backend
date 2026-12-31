-- 已有数据库升级脚本（可重复执行）：聊天消息增加客户端幂等ID（发送重试去重）
USE `zchat`;

-- 仅在列缺失时添加
SET @sql = (
  SELECT IF(COUNT(*) = 0,
    'ALTER TABLE `chat_message` ADD COLUMN `client_msg_id` varchar(64) DEFAULT NULL COMMENT ''客户端消息幂等ID，发送重试去重'' AFTER `data`',
    'SELECT 1')
  FROM information_schema.columns
  WHERE table_schema = DATABASE()
    AND table_name = 'chat_message'
    AND column_name = 'client_msg_id'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 仅在唯一索引缺失时添加
SET @sql = (
  SELECT IF(COUNT(*) = 0,
    'ALTER TABLE `chat_message` ADD UNIQUE KEY `uk_sender_client_msg` (`send_user_id`, `client_msg_id`)',
    'SELECT 1')
  FROM information_schema.statistics
  WHERE table_schema = DATABASE()
    AND table_name = 'chat_message'
    AND index_name = 'uk_sender_client_msg'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
