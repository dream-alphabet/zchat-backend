-- 旧库补齐 ngram 全文索引（可重复执行；新库 init.sql 已包含，无需执行）
SET @sql = (
  SELECT IF(COUNT(*) = 0,
    'ALTER TABLE `user` ADD FULLTEXT INDEX `idx_ft_nickname` (`nickname`) WITH PARSER ngram',
    'SELECT 1')
  FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'user'
    AND column_name = 'nickname' AND index_type = 'FULLTEXT'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(COUNT(*) = 0,
    'ALTER TABLE `group_info` ADD FULLTEXT INDEX `idx_ft_group_name` (`group_name`) WITH PARSER ngram',
    'SELECT 1')
  FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'group_info'
    AND column_name = 'group_name' AND index_type = 'FULLTEXT'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(COUNT(*) = 0,
    'ALTER TABLE `user_contact` ADD FULLTEXT INDEX `idx_ft_remark` (`remark`) WITH PARSER ngram',
    'SELECT 1')
  FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'user_contact'
    AND column_name = 'remark' AND index_type = 'FULLTEXT'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(COUNT(*) = 0,
    'ALTER TABLE `user_contact` ADD FULLTEXT INDEX `idx_ft_group_nickname` (`group_nickname`) WITH PARSER ngram',
    'SELECT 1')
  FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'user_contact'
    AND column_name = 'group_nickname' AND index_type = 'FULLTEXT'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(COUNT(*) = 0,
    'ALTER TABLE `chat_message` ADD FULLTEXT INDEX `idx_ft_message_content` (`message_content`) WITH PARSER ngram',
    'SELECT 1')
  FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'chat_message'
    AND column_name = 'message_content' AND index_type = 'FULLTEXT'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(COUNT(*) = 0,
    'ALTER TABLE `chat_message` ADD FULLTEXT INDEX `idx_ft_file_name` (`file_name`) WITH PARSER ngram',
    'SELECT 1')
  FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'chat_message'
    AND column_name = 'file_name' AND index_type = 'FULLTEXT'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
