-- --------------------------------------------------------
-- 主机:                           192.168.200.130
-- 服务器版本:                        8.0.27 - MySQL Community Server - GPL
-- 服务器操作系统:                      Linux
-- HeidiSQL 版本:                  12.7.0.6850
-- --------------------------------------------------------

/*!40101 SET @OLD_CHARACTER_SET_CLIENT=@@CHARACTER_SET_CLIENT */;
/*!40101 SET NAMES utf8 */;
/*!50503 SET NAMES utf8mb4 */;
/*!40103 SET @OLD_TIME_ZONE=@@TIME_ZONE */;
/*!40103 SET TIME_ZONE='+00:00' */;
/*!40014 SET @OLD_FOREIGN_KEY_CHECKS=@@FOREIGN_KEY_CHECKS, FOREIGN_KEY_CHECKS=0 */;
/*!40101 SET @OLD_SQL_MODE=@@SQL_MODE, SQL_MODE='NO_AUTO_VALUE_ON_ZERO' */;
/*!40111 SET @OLD_SQL_NOTES=@@SQL_NOTES, SQL_NOTES=0 */;


-- 导出 zchat 的数据库结构
CREATE DATABASE IF NOT EXISTS `zchat` /*!40100 DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci */ /*!80016 DEFAULT ENCRYPTION='N' */;
USE `zchat`;

-- 导出  表 zchat.chat_file 结构
CREATE TABLE IF NOT EXISTS `chat_file` (
  `id` int unsigned NOT NULL AUTO_INCREMENT COMMENT '文件id',
  `file_size` bigint NOT NULL COMMENT '文件大小, 单位字节',
  `file_type` tinyint(1) NOT NULL COMMENT '文件类型, 0-图片, 1-视频, 2-文件',
  `file_hash` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '文件哈希',
  PRIMARY KEY (`id`),
  UNIQUE KEY `file_size_file_hash` (`file_size`,`file_hash`)
) ENGINE=InnoDB AUTO_INCREMENT=26 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='聊天文件表';

-- 数据导出被取消选择。

-- 聊天记录快照引用的文件关系，供文件鉴权按文件id索引查询
CREATE TABLE IF NOT EXISTS `chat_record_file` (
  `message_id` bigint NOT NULL COMMENT '聊天记录消息id',
  `file_id` int unsigned NOT NULL COMMENT '快照中引用的文件id',
  PRIMARY KEY (`message_id`,`file_id`),
  KEY `idx_file_id` (`file_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='聊天记录快照文件关系表';

-- 消息收藏表（保存收藏时的消息快照，原消息撤回后列表展示失效）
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

-- 收藏快照引用的文件关系，供文件鉴权与孤儿清理查询
CREATE TABLE IF NOT EXISTS `chat_favorite_file` (
  `favorite_id` bigint NOT NULL COMMENT '收藏id',
  `file_id` int unsigned NOT NULL COMMENT '收藏快照引用的文件id',
  PRIMARY KEY (`favorite_id`,`file_id`),
  KEY `idx_file_id` (`file_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='收藏快照文件关系表';

-- 导出  表 zchat.chat_message 结构
CREATE TABLE IF NOT EXISTS `chat_message` (
  `message_id` bigint NOT NULL AUTO_INCREMENT COMMENT '消息自增ID',
  `session_id` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '会话ID',
  `message_type` tinyint NOT NULL COMMENT '消息类型',
  `message_content` varchar(2000) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '消息内容',
  `send_user_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '发送人ID, 如果消息类型为系统通知时为空',
  `send_time` bigint NOT NULL COMMENT '发送时间',
  `contact_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '接收联系人ID',
  `contact_type` tinyint(1) NOT NULL COMMENT '联系人类型 0:单聊 1:群聊',
  `file_id` int unsigned DEFAULT NULL COMMENT '文件id, 消息类型为文件时有值',
  `file_name` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '文件名',
  `file_type` int DEFAULT NULL COMMENT '文件类型',
  `file_size` bigint DEFAULT NULL COMMENT '文件大小',
  `status` tinyint(1) NOT NULL COMMENT '状态 0:正在发送 1:已发送 2:已撤回',
  `data` json DEFAULT NULL COMMENT '消息附加数据，某些消息类型可能有附加数据，json格式',
  `client_msg_id` varchar(64) DEFAULT NULL COMMENT '客户端消息幂等ID，发送重试去重',
  PRIMARY KEY (`message_id`) USING BTREE,
  KEY `idx_session_id` (`session_id`) USING BTREE,
  KEY `idx_session_message` (`session_id`,`message_id`) USING BTREE,
  KEY `send_time` (`send_time`),
  KEY `idx_file_id` (`file_id`),
  KEY `idx_contact_send_time` (`contact_id`,`send_time`),
  KEY `idx_session_status_message` (`session_id`,`status`,`message_id`,`send_time`),
  UNIQUE KEY `uk_sender_client_msg` (`send_user_id`,`client_msg_id`),
  FULLTEXT KEY `idx_ft_message_content` (`message_content`) /*!50100 WITH PARSER `ngram` */ ,
  FULLTEXT KEY `idx_ft_file_name` (`file_name`) /*!50100 WITH PARSER `ngram` */ 
) ENGINE=InnoDB AUTO_INCREMENT=50 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci ROW_FORMAT=DYNAMIC COMMENT='聊天消息表';

-- 数据导出被取消选择。

-- 导出  表 zchat.chat_session 结构
CREATE TABLE IF NOT EXISTS `chat_session` (
  `session_id` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '会话ID',
  `last_message` varchar(2000) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '最后接受的消息',
  `last_receive_time` bigint DEFAULT NULL COMMENT '最后接受消息时间(时间戳毫秒)',
  PRIMARY KEY (`session_id`) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci ROW_FORMAT=DYNAMIC COMMENT='会话表';

-- 数据导出被取消选择。

-- 导出  表 zchat.chat_session_user 结构
CREATE TABLE IF NOT EXISTS `chat_session_user` (
  `user_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '用户ID',
  `contact_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '联系人ID',
  `session_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '会话ID',
  `clear_time` bigint NOT NULL DEFAULT '0' COMMENT '用户清空会话时间(0表示未清空)',
  PRIMARY KEY (`user_id`,`contact_id`) USING BTREE,
  KEY `idx_user_id` (`user_id`) USING BTREE,
  KEY `idx_session_id` (`session_id`) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci ROW_FORMAT=DYNAMIC COMMENT='会话用户表';

-- 数据导出被取消选择。

-- 导出  表 zchat.group_info 结构
CREATE TABLE IF NOT EXISTS `group_info` (
  `group_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '群ID',
  `group_name` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '群名称',
  `group_owner_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '群主id',
  `group_notice` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '群公告',
  `join_type` tinyint(1) NOT NULL DEFAULT '1' COMMENT '0:直接加入 1:需要验证',
  `status` tinyint(1) NOT NULL DEFAULT '0' COMMENT '状态 0:正常 1:解散',
  `create_time` bigint NOT NULL COMMENT '创建时间',
  `active_group_name` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci GENERATED ALWAYS AS (if((`status` = 0),`group_name`,NULL)) STORED COMMENT '仅正常群有值，用于正常群名唯一、已解散群不占用群名',
  PRIMARY KEY (`group_id`) USING BTREE,
  UNIQUE KEY `uk_active_group_name` (`active_group_name`),
  FULLTEXT KEY `idx_ft_group_name` (`group_name`) /*!50100 WITH PARSER `ngram` */ 
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci ROW_FORMAT=DYNAMIC COMMENT='群组表';

-- 导出  表 zchat.group_admin 结构
CREATE TABLE IF NOT EXISTS `group_admin` (
  `group_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '群ID',
  `user_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '管理员用户ID',
  `create_time` bigint NOT NULL COMMENT '任命时间',
  PRIMARY KEY (`group_id`,`user_id`) USING BTREE,
  KEY `idx_user_id` (`user_id`) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci ROW_FORMAT=DYNAMIC COMMENT='群管理员表';

-- 数据导出被取消选择。

-- 导出  表 zchat.moments_comment 结构
CREATE TABLE IF NOT EXISTS `moments_comment` (
  `id` int unsigned NOT NULL AUTO_INCREMENT,
  `post_id` int unsigned NOT NULL COMMENT '动态ID',
  `user_id` varchar(50) NOT NULL COMMENT '评论者ID',
  `parent_id` int unsigned DEFAULT NULL COMMENT '父评论ID(null表示一级评论，非空表示非一级评论)',
  `reply_to_user_id` varchar(50) DEFAULT NULL COMMENT '回复给哪个用户ID（冗余，便于前端展示@）',
  `content` varchar(600) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '评论内容',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '0-正常, -1-删除',
  `create_time` datetime(3) NOT NULL DEFAULT (now(3)) COMMENT '发布时间',
  PRIMARY KEY (`id`),
  KEY `parent_id` (`parent_id`),
  KEY `post_id` (`post_id`),
  KEY `idx_post_status_time` (`post_id`,`status`,`create_time`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='评论表';

-- 数据导出被取消选择。

-- 导出  表 zchat.moments_like 结构
CREATE TABLE IF NOT EXISTS `moments_like` (
  `post_id` int unsigned NOT NULL COMMENT '动态ID',
  `user_id` varchar(50) NOT NULL COMMENT '点赞者ID',
  `create_time` datetime(3) NOT NULL DEFAULT (now(3)) COMMENT '点赞时间',
  PRIMARY KEY (`post_id`,`user_id`),
  KEY `idx_post_time` (`post_id`,`create_time`,`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='朋友圈点赞记录';

-- 数据导出被取消选择。

-- 导出  表 zchat.moments_media 结构
CREATE TABLE IF NOT EXISTS `moments_media` (
  `id` int unsigned NOT NULL AUTO_INCREMENT,
  `post_id` int unsigned NOT NULL COMMENT '关联的动态ID',
  `user_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '发布者ID',
  `media_type` tinyint NOT NULL COMMENT '1-图片, 2-视频',
  `file_id` int unsigned NOT NULL COMMENT '文件id',
  `file_name` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '文件名',
  `sort_order` tinyint NOT NULL COMMENT '排序序号（0~8）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `post_id_sort_order` (`post_id`,`sort_order`),
  KEY `idx_file_id` (`file_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='动态多媒体资源';

-- 数据导出被取消选择。

-- 导出  表 zchat.moments_post 结构
CREATE TABLE IF NOT EXISTS `moments_post` (
  `id` int unsigned NOT NULL AUTO_INCREMENT COMMENT '动态ID，全局唯一',
  `user_id` varchar(50) NOT NULL COMMENT '发布者用户ID（分片键）',
  `content` text COMMENT '文字内容（纯文本，不含富文本）',
  `visible_type` tinyint NOT NULL DEFAULT '0' COMMENT '可见类型: 0-公开, 1-私密(仅自己), 2-部分可见, 3-不给谁看',
  `visible_users` json DEFAULT NULL COMMENT '当visible_type=2或3时，存储具体user_id列表（JSON数组）',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '状态: 0-正常, -1-已删除(软删)',
  `create_time` datetime(3) NOT NULL DEFAULT (now(3)) COMMENT '创建时间(发布时间)',
  PRIMARY KEY (`id`),
  KEY `user_id_create_time` (`user_id`,`create_time`),
  KEY `idx_create_time` (`create_time`),
  KEY `idx_status_create_time` (`status`,`create_time`),
  KEY `idx_user_status_create_time` (`user_id`,`status`,`create_time`)
) ENGINE=InnoDB AUTO_INCREMENT=3 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='朋友圈动态表';

-- 数据导出被取消选择。

-- 导出  表 zchat.user 结构
CREATE TABLE IF NOT EXISTS `user` (
  `user_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '用户id',
  `email` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '邮箱',
  `nickname` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '用户昵称，长度为5-12位',
  `password` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '密码，字母数字下划线特殊字符，8-20位',
  `join_type` tinyint NOT NULL DEFAULT (1) COMMENT '添加类型，0: 不需要同意直接加 1: 需要验证',
  `gender` tinyint DEFAULT NULL COMMENT '性别，0: 女 1: 男',
  `person_desc` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '个性签名，最长200字',
  `create_time` bigint NOT NULL COMMENT '创建时间(注册时间)',
  `last_login_time` bigint DEFAULT NULL COMMENT '最后一次登录时间',
  `last_off_time` bigint DEFAULT NULL COMMENT '最后一次下线时间',
  PRIMARY KEY (`user_id`),
  UNIQUE KEY `email` (`email`),
  UNIQUE KEY `nickname` (`nickname`),
  FULLTEXT KEY `ft_nickname` (`nickname`) /*!50100 WITH PARSER `ngram` */ 
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户表';

-- 数据导出被取消选择。

-- 导出  表 zchat.user_contact 结构
CREATE TABLE IF NOT EXISTS `user_contact` (
  `user_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '用户ID',
  `contact_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '联系人ID或者群组ID',
  `contact_type` tinyint(1) NOT NULL COMMENT '联系人类型 0:好友 1:群组',
  `status` tinyint(1) NOT NULL COMMENT '状态 0:非好友 1:好友 2:已删除好友 3:被好友删除 4:已拉黑好友 5:被好友拉黑',
  `remark` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注，可以为空',
  `group_nickname` varchar(20) DEFAULT NULL COMMENT '在群聊中的昵称，可以为空',
  `disturb` tinyint(1) NOT NULL DEFAULT '0' COMMENT '消息免打扰 0:关闭 1:开启',
  `permission` tinyint(1) NOT NULL DEFAULT '0' COMMENT '朋友圈权限 0:允许看朋友圈 1:仅聊天(仅好友有效)',
  `is_top` tinyint(1) NOT NULL DEFAULT '0' COMMENT '会话置顶 0:未置顶 1:置顶',
  `create_time` bigint NOT NULL COMMENT '创建时间',
  `update_time` bigint NOT NULL COMMENT '更新时间',
  PRIMARY KEY (`user_id`,`contact_id`) USING BTREE,
  KEY `idx_contact_id` (`contact_id`) USING BTREE,
  FULLTEXT KEY `idx_ft_remark` (`remark`) /*!50100 WITH PARSER `ngram` */ ,
  FULLTEXT KEY `idx_ft_group_nickname` (`group_nickname`) /*!50100 WITH PARSER `ngram` */ 
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci ROW_FORMAT=DYNAMIC COMMENT='联系人';

-- 数据导出被取消选择。

-- 导出  表 zchat.user_contact_apply 结构
CREATE TABLE IF NOT EXISTS `user_contact_apply` (
  `apply_id` int NOT NULL AUTO_INCREMENT COMMENT '自增ID',
  `apply_user_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '申请人id',
  `receive_user_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '接收人id',
  `contact_type` tinyint(1) NOT NULL COMMENT '联系人类型 0:好友 1:群组',
  `contact_id` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '联系人或者群组id',
  `status` tinyint(1) NOT NULL DEFAULT '0' COMMENT '状态 0:待处理 1:已同意  2:已拒绝',
  `apply_info` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '申请信息',
  `apply_remark` varchar(20) DEFAULT NULL COMMENT '申请备注(申请人给接收人设置的备注)',
  `apply_permission` tinyint(1) DEFAULT NULL COMMENT '申请权限 0:允许看朋友圈\r\n  1:仅聊天(仅私聊申请有效)',
  `handle_remark` varchar(20) DEFAULT NULL COMMENT '处理备注(接收人给申请人设置的备注)',
  `handle_permission` tinyint(1) DEFAULT NULL COMMENT '处理权限 0:允许看朋友圈\r\n  1:仅聊天(仅私聊申请有效)',
  `apply_time` bigint NOT NULL COMMENT '申请时间',
  `handle_time` bigint DEFAULT NULL COMMENT '处理时间',
  PRIMARY KEY (`apply_id`) USING BTREE,
  UNIQUE KEY `uk_apply_user_contact` (`apply_user_id`,`contact_id`),
  KEY `idx_receive_apply` (`receive_user_id`,`apply_time`)
) ENGINE=InnoDB AUTO_INCREMENT=3 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci ROW_FORMAT=DYNAMIC COMMENT='联系人申请';

-- 数据导出被取消选择。

/*!40103 SET TIME_ZONE=IFNULL(@OLD_TIME_ZONE, 'system') */;
/*!40101 SET SQL_MODE=IFNULL(@OLD_SQL_MODE, '') */;
/*!40014 SET FOREIGN_KEY_CHECKS=IFNULL(@OLD_FOREIGN_KEY_CHECKS, 1) */;
/*!40101 SET CHARACTER_SET_CLIENT=@OLD_CHARACTER_SET_CLIENT */;
/*!40111 SET SQL_NOTES=IFNULL(@OLD_SQL_NOTES, 1) */;

CREATE TABLE IF NOT EXISTS group_file_folder (
  id bigint NOT NULL AUTO_INCREMENT,
  group_id varchar(50) NOT NULL,
  folder_name varchar(50) NOT NULL,
  creator_id varchar(50) NOT NULL,
  creator_name varchar(100) NOT NULL,
  create_time bigint NOT NULL,
  update_time bigint NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_group_folder_name (group_id, folder_name),
  KEY idx_group_create (group_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS group_file (
  id bigint NOT NULL AUTO_INCREMENT,
  group_id varchar(50) NOT NULL,
  folder_id bigint NULL,
  file_id int unsigned NOT NULL,
  file_name varchar(200) NOT NULL,
  file_size bigint NOT NULL,
  file_type tinyint(1) NOT NULL,
  uploader_id varchar(50) NOT NULL,
  uploader_name varchar(100) NOT NULL,
  create_time bigint NOT NULL,
  update_time bigint NOT NULL,
  PRIMARY KEY (id),
  KEY idx_group_folder_time (group_id, folder_id, create_time, id),
  KEY idx_file_id (file_id),
  KEY idx_folder_id (folder_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS group_file_upload (
  upload_id varchar(36) NOT NULL,
  group_id varchar(50) NOT NULL,
  folder_id bigint NULL,
  user_id varchar(50) NOT NULL,
  file_name varchar(200) NOT NULL,
  file_size bigint NOT NULL,
  file_type tinyint(1) NOT NULL,
  chunk_size int NOT NULL,
  total_chunks int NOT NULL,
  uploaded_chunks int NOT NULL DEFAULT 0,
  fingerprint varchar(255) NOT NULL,
  status tinyint(1) NOT NULL DEFAULT 0,
  result_file_id bigint NULL,
  create_time bigint NOT NULL,
  update_time bigint NOT NULL,
  expire_time bigint NOT NULL,
  PRIMARY KEY (upload_id),
  KEY idx_resume (user_id, group_id, status, expire_time),
  KEY idx_expire (expire_time),
  KEY idx_group_status (group_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
