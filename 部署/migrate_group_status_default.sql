-- 已有数据库升级脚本：群状态默认值改为正常(0)
USE `zchat`;

ALTER TABLE `group_info` ALTER COLUMN `status` SET DEFAULT '0';
