-- 使用 ngram 分词器支持中文昵称搜索
ALTER TABLE `user` 
ADD FULLTEXT INDEX `idx_ft_nickname` (`nickname`) WITH PARSER ngram;

ALTER TABLE `group_info`
ADD FULLTEXT INDEX `idx_ft_group_name` (`group_name`) WITH PARSER ngram;

ALTER TABLE `user_contact`
	ADD FULLTEXT INDEX `idx_ft_remark` (`remark`) WITH PARSER ngram;

ALTER TABLE `user_contact`
	ADD FULLTEXT INDEX `idx_ft_group_nickname` (`group_nickname`) WITH PARSER ngram;

ALTER TABLE `chat_message`
	ADD FULLTEXT INDEX `idx_ft_message_content` (`message_content`) WITH PARSER ngram;

ALTER TABLE `chat_message`
	ADD FULLTEXT INDEX `idx_ft_file_name` (`file_name`) WITH PARSER ngram;
