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
