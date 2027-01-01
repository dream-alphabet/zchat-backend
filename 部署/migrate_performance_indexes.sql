-- 已有数据库升级脚本（可重复执行）：未读同步与朋友圈时间线相关索引
USE `zchat`;

SET @sql = (
  SELECT IF(
    COUNT(*) = 0,
    'ALTER TABLE `chat_message` ADD INDEX `idx_session_status_message` (`session_id`,`status`,`message_id`,`send_time`)',
    'SELECT 1'
  )
  FROM information_schema.statistics
  WHERE table_schema = DATABASE()
    AND table_name = 'chat_message'
    AND index_name = 'idx_session_status_message'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    COUNT(*) = 0,
    'ALTER TABLE `moments_post` ADD INDEX `idx_status_create_time` (`status`,`create_time`)',
    'SELECT 1'
  )
  FROM information_schema.statistics
  WHERE table_schema = DATABASE()
    AND table_name = 'moments_post'
    AND index_name = 'idx_status_create_time'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    COUNT(*) = 0,
    'ALTER TABLE `moments_post` ADD INDEX `idx_user_status_create_time` (`user_id`,`status`,`create_time`)',
    'SELECT 1'
  )
  FROM information_schema.statistics
  WHERE table_schema = DATABASE()
    AND table_name = 'moments_post'
    AND index_name = 'idx_user_status_create_time'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    COUNT(*) = 0,
    'ALTER TABLE `moments_comment` ADD INDEX `idx_post_status_time` (`post_id`,`status`,`create_time`,`id`)',
    'SELECT 1'
  )
  FROM information_schema.statistics
  WHERE table_schema = DATABASE()
    AND table_name = 'moments_comment'
    AND index_name = 'idx_post_status_time'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    COUNT(*) = 0,
    'ALTER TABLE `moments_like` ADD INDEX `idx_post_time` (`post_id`,`create_time`,`user_id`)',
    'SELECT 1'
  )
  FROM information_schema.statistics
  WHERE table_schema = DATABASE()
    AND table_name = 'moments_like'
    AND index_name = 'idx_post_time'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
