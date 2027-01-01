-- 已有数据库升级脚本：消息收藏表 + 收藏快照文件关系表
USE `zchat`;

CREATE TABLE IF NOT EXISTS `chat_favorite` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '收藏id',
  `user_id` varchar(50) NOT NULL COMMENT '收藏用户id',
  `message_id` bigint NOT NULL COMMENT '原消息id',
  `message_type` tinyint NOT NULL COMMENT '消息类型',
  `message_content` varchar(2000) NOT NULL DEFAULT '' COMMENT '收藏时的消息内容',
  `send_user_id` varchar(50) DEFAULT NULL COMMENT '发送人id',
  `send_user_nickname` varchar(100) DEFAULT NULL COMMENT '发送人昵称(收藏时)',
  `send_time` bigint NOT NULL COMMENT '消息发送时间',
  `contact_id` varchar(50) NOT NULL COMMENT '来源会话联系人id',
  `contact_type` tinyint(1) NOT NULL COMMENT '来源会话类型 0:单聊 1:群聊',
  `file_id` int unsigned DEFAULT NULL COMMENT '文件id',
  `file_name` varchar(200) DEFAULT NULL COMMENT '文件名',
  `file_type` int DEFAULT NULL COMMENT '文件类型',
  `file_size` bigint DEFAULT NULL COMMENT '文件大小',
  `data` json DEFAULT NULL COMMENT '消息附加数据快照',
  `create_time` bigint NOT NULL COMMENT '收藏时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_message` (`user_id`,`message_id`),
  KEY `idx_message_id` (`message_id`),
  KEY `idx_user_time` (`user_id`,`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='消息收藏表';

CREATE TABLE IF NOT EXISTS `chat_favorite_file` (
  `favorite_id` bigint NOT NULL COMMENT '收藏id',
  `file_id` int unsigned NOT NULL COMMENT '收藏快照引用的文件id',
  PRIMARY KEY (`favorite_id`,`file_id`),
  KEY `idx_file_id` (`file_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='收藏快照文件关系表';
