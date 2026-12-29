-- 已有数据库升级脚本：聊天记录快照文件关系表 + 回填已校验快照
USE `zchat`;

CREATE TABLE IF NOT EXISTS `chat_record_file` (
  `message_id` bigint NOT NULL COMMENT '聊天记录消息id',
  `file_id` int unsigned NOT NULL COMMENT '快照中引用的文件id',
  PRIMARY KEY (`message_id`,`file_id`),
  KEY `idx_file_id` (`file_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='聊天记录快照文件关系表';

INSERT IGNORE INTO chat_record_file(message_id, file_id)
SELECT cm.message_id, jt.file_id
FROM chat_message cm
JOIN JSON_TABLE(cm.data, '$.messages[*]' COLUMNS (file_id INT PATH '$.fileId')) jt
WHERE cm.message_type = 8
  AND cm.data IS NOT NULL
  AND JSON_EXTRACT(cm.data, '$.fileAccessVerified') = 1
  AND jt.file_id IS NOT NULL;
