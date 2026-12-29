package code.dream.zchat.mapper;

import code.dream.zchat.websocket.entity.UnreadCountDO;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.InputStream;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

// 仅在提供 ZCHAT_MYSQL_TEST_URL 时跑真实 MySQL（默认 mvn test 跳过），所有数据在事务里回滚
@EnabledIfEnvironmentVariable(named = "ZCHAT_MYSQL_TEST_URL", matches = ".+")
class ChatMessageMapperMysqlTest {

    @Test
    void fileAccessAndUnreadSqlWorkOnRealMysql() throws Exception {
        PooledDataSource dataSource = new PooledDataSource(
                "com.mysql.cj.jdbc.Driver",
                System.getenv("ZCHAT_MYSQL_TEST_URL"),
                System.getenv().getOrDefault("ZCHAT_MYSQL_TEST_USER", "root"),
                System.getenv().getOrDefault("ZCHAT_MYSQL_TEST_PASSWORD", ""));
        Configuration configuration = new Configuration(
                new Environment("test", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        try (InputStream in = Resources.getResourceAsStream("mapper/ChatMessageMapper.xml")) {
            new XMLMapperBuilder(in, configuration, "mapper/ChatMessageMapper.xml",
                    configuration.getSqlFragments()).parse();
        }
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);

        try (SqlSession session = factory.openSession(false)) {
            Connection conn = session.getConnection();
            // 清理测试前缀数据并提交，避免上次失败残留；测试数据本身在事务里回滚
            conn.setAutoCommit(true);
            cleanup(conn);
            conn.setAutoCommit(false);
            try {
                setup(conn);

                ChatMessageMapper mapper = session.getMapper(ChatMessageMapper.class);
                assertThat(mapper.countDirectFileAccess(7001, "T_U1")).isEqualTo(1);
                assertThat(mapper.countDirectFileAccess(7001, "T_OTHER")).isZero();
                // 群聊入群前的文件不算可访问，入群后的可以
                assertThat(mapper.countDirectFileAccess(7003, "T_U1")).isZero();
                assertThat(mapper.countDirectFileAccess(7004, "T_U1")).isEqualTo(1);
                // 已撤回消息的文件不再允许访问
                assertThat(mapper.countDirectFileAccess(7005, "T_U1")).isZero();
                // 批量校验与单个校验结果一致
                assertThat(mapper.selectDirectAccessibleFileIds(List.of(7001, 7003, 7004, 7005), "T_U1"))
                        .containsExactlyInAnyOrder(7001, 7004);
                // 只有服务端打过校验标记的快照才参与文件鉴权
                assertThat(mapper.countSnapshotFileAccess(7001, "T_U1")).isEqualTo(1);
                assertThat(mapper.countSnapshotFileAccess(7002, "T_U1")).isZero();

                List<UnreadCountDO> unread = mapper.getUnreadCount("T_U1", 0L);
                Map<String, Integer> countBySession = unread.stream()
                        .collect(Collectors.toMap(UnreadCountDO::getSessionId, UnreadCountDO::getUnreadCount));
                assertThat(countBySession.get("t_deleted")).isNull();
                assertThat(countBySession.get("ts1")).isEqualTo(1);
            } finally {
                // 测试数据是用 JDBC 直接插入的，MyBatis 没标记 dirty，必须用连接显式回滚
                conn.rollback();
            }
        }
    }

    private void cleanup(Connection conn) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.executeUpdate("delete crf from chat_record_file crf join chat_message cm on cm.message_id = crf.message_id where cm.session_id in ('ts1','tg1','t_deleted')");
            st.executeUpdate("delete from chat_message where session_id in ('ts1','tg1','t_deleted')");
            st.executeUpdate("delete from chat_session_user where user_id in ('T_U1','T_U2') and session_id in ('ts1','tg1','t_deleted')");
            st.executeUpdate("delete from user_contact where user_id = 'T_U1' and contact_id = 'T_G1'");
        }
    }

    private void setup(Connection conn) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "insert into chat_session_user(user_id, contact_id, session_id) values (?, ?, ?)")) {
            ps.setString(1, "T_U1");
            ps.setString(2, "T_U2");
            ps.setString(3, "ts1");
            ps.addBatch();
            ps.setString(1, "T_U1");
            ps.setString(2, "T_G1");
            ps.setString(3, "tg1");
            ps.addBatch();
            ps.executeBatch();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "insert into user_contact(user_id, contact_id, contact_type, status, create_time, update_time) values ('T_U1','T_G1',1,1,500,500)")) {
            ps.executeUpdate();
        }
        String sql = "insert into chat_message(session_id,message_type,message_content,send_user_id,send_time,contact_id,contact_type,file_id,status,data) values (?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            insert(ps, "ts1", 1, "file", "T_U2", 100, "T_U2", 0, 7001, 1, null);
            insert(ps, "ts1", 8, "[1条聊天记录]", "T_U2", 100, "T_U2", 0, null, 1,
                    "{\"fileAccessVerified\":1,\"messages\":[{\"fileId\":7001}]}");
            insert(ps, "ts1", 8, "[1条聊天记录]", "T_U2", 100, "T_U2", 0, null, 1,
                    "{\"messages\":[{\"fileId\":7002}]}");
            insert(ps, "tg1", 1, "old", "T_U2", 100, "T_G1", 1, 7003, 1, null);
            insert(ps, "tg1", 1, "new", "T_U2", 600, "T_G1", 1, 7004, 1, null);
            insert(ps, "ts1", 1, "recalled", "T_U2", 650, "T_U2", 0, 7005, 2, null);
            insert(ps, "ts1", 0, "hi", "T_U2", 900, "T_U1", 0, null, 1, null);
            insert(ps, "t_deleted", 0, "gone", "T_U2", 900, "T_U1", 0, null, 1, null);
        }
        // 服务端校验过的聊天记录快照在关系表里写入文件引用
        try (Statement st = conn.createStatement()) {
            st.executeUpdate("insert into chat_record_file(message_id, file_id) "
                    + "select message_id, 7001 from chat_message "
                    + "where session_id = 'ts1' and message_type = 8 "
                    + "and json_extract(data, '$.fileAccessVerified') = 1");
            st.executeUpdate("insert into chat_record_file(message_id, file_id) "
                    + "select message_id, 7002 from chat_message "
                    + "where session_id = 'ts1' and message_type = 8 "
                    + "and json_extract(data, '$.fileAccessVerified') is null");
        }
    }

    private void insert(PreparedStatement ps, String sessionId, int type, String content, String sendUserId,
                        long sendTime, String contactId, int contactType, Integer fileId, int status,
                        String data) throws Exception {
        ps.setString(1, sessionId);
        ps.setInt(2, type);
        ps.setString(3, content);
        ps.setString(4, sendUserId);
        ps.setLong(5, sendTime);
        ps.setString(6, contactId);
        ps.setInt(7, contactType);
        if (fileId == null) {
            ps.setNull(8, java.sql.Types.INTEGER);
        } else {
            ps.setInt(8, fileId);
        }
        ps.setInt(9, status);
        if (data == null) {
            ps.setNull(10, java.sql.Types.VARCHAR);
        } else {
            ps.setString(10, data);
        }
        ps.addBatch();
        ps.executeBatch();
    }
}
