package code.dream.zchat.mapper;

import code.dream.zchat.entity.res.chat.ChatSessionRes;
import code.dream.zchat.entity.res.contact.ContactApplyRes;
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
import java.sql.ResultSet;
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
        for (String mapperXml : List.of("mapper/ChatMessageMapper.xml", "mapper/ChatSessionUserMapper.xml",
                "mapper/UserContactApplyMapper.xml")) {
            try (InputStream in = Resources.getResourceAsStream(mapperXml)) {
                new XMLMapperBuilder(in, configuration, mapperXml, configuration.getSqlFragments()).parse();
            }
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
                // 用户清空会话(clear_time)之前的文件不可访问，之后的可以
                assertThat(mapper.countDirectFileAccess(7006, "T_U1")).isZero();
                assertThat(mapper.countDirectFileAccess(7007, "T_U1")).isEqualTo(1);
                // 批量校验与单个校验结果一致
                // 只有服务端打过校验标记的快照才参与文件鉴权；清空时间之前的快照也不可访问
                assertThat(mapper.countSnapshotFileAccess(7001, "T_U1")).isEqualTo(1);
                assertThat(mapper.countSnapshotFileAccess(7002, "T_U1")).isZero();
                assertThat(mapper.countSnapshotFileAccess(7006, "T_U1")).isZero();
                assertThat(mapper.countSnapshotFileAccess(7008, "T_U1")).isEqualTo(1);
                // 合并查询与单个校验一致（直连文件 + 已校验快照文件）
                assertThat(mapper.selectAccessibleFileIds(List.of(7001, 7002, 7006, 7007, 7008), "T_U1"))
                        .containsExactlyInAnyOrder(7001, 7007, 7008);

                // 未读同步聚合 at_me：群聊里 @ 我 或 @所有人 的未读消息标记 atMe，单聊不算
                Map<String, UnreadCountDO> unread = mapper.getUnreadCountWithCursors("T_U1", 0L, null).stream()
                        .collect(Collectors.toMap(UnreadCountDO::getSessionId, u -> u));
                assertThat(unread.get("tg1").getAtMe()).isTrue();
                assertThat(unread.get("ts1").getAtMe()).isFalse();

                // 会话列表按 clear_time <= last_receive_time 判断是否显示；清空后新消息到达才重新出现
                ChatSessionUserMapper sessionUserMapper = session.getMapper(ChatSessionUserMapper.class);
                List<String> sessions = sessionUserMapper.getSessionList("T_U1").stream()
                        .map(ChatSessionRes::getSessionId).toList();
                assertThat(sessions).contains("ts1", "tg1").doesNotContain("t_cleared");
                try (Statement st = conn.createStatement()) {
                    st.executeUpdate("update chat_session set last_receive_time = 600 where session_id = 't_cleared'");
                }
                // 绕过 MyBatis 的 JDBC 更新不会清 MyBatis 一级缓存
                session.clearCache();
                sessions = sessionUserMapper.getSessionList("T_U1").stream()
                        .map(ChatSessionRes::getSessionId).toList();
                assertThat(sessions).contains("t_cleared");

                // 重新加好友 upsert 保留已有 clear_time，不会被重置为 0
                sessionUserMapper.upsertSessionUser("T_U1", "T_U3", "t_cleared");
                assertThat(queryClearTime(conn, "T_U1", "T_U3")).isEqualTo(500L);
                sessionUserMapper.clearSessionUser("T_U1", "T_U3", 700L);
                assertThat(queryClearTime(conn, "T_U1", "T_U3")).isEqualTo(700L);

                // 好友申请游标覆盖已统计过的申请，即使 apply_time > lastOffTime 也不能重复返回
                UserContactApplyMapper applyMapper = session.getMapper(UserContactApplyMapper.class);
                UnreadCountDO firstApply = applyMapper.getUnreadCountWithCursor("T_APPLY_USER", 500L, null);
                assertThat(firstApply).isNotNull();
                assertThat(firstApply.getUnreadCount()).isEqualTo(1);
                assertThat(firstApply.getLastMessageId()).isNotNull();
                UnreadCountDO afterCursor = applyMapper.getUnreadCountWithCursor(
                        "T_APPLY_USER", 500L, firstApply.getLastMessageId());
                assertThat(afterCursor == null ? 0 : afterCursor.getUnreadCount()).isZero();

                // 群申请按当前群主/有效管理员可见，普通成员、已退出管理员、已解散群不可见
                List<ContactApplyRes> ownerApplies = session.selectList(
                        "code.dream.zchat.mapper.UserContactApplyMapper.getApplyList",
                        Map.of("userId", "TM_OWNER"));
                assertThat(ownerApplies).extracting(ContactApplyRes::getContactId).containsExactly("TM_G1");
                List<ContactApplyRes> adminApplies = session.selectList(
                        "code.dream.zchat.mapper.UserContactApplyMapper.getApplyList",
                        Map.of("userId", "TM_ADMIN"));
                assertThat(adminApplies).extracting(ContactApplyRes::getContactId).containsExactly("TM_G1");
                assertThat(session.selectList(
                        "code.dream.zchat.mapper.UserContactApplyMapper.getApplyList",
                        Map.of("userId", "TM_STALE"))).isEmpty();
                assertThat(session.selectList(
                        "code.dream.zchat.mapper.UserContactApplyMapper.getApplyList",
                        Map.of("userId", "TM_NORMAL"))).isEmpty();
                assertThat(session.selectList(
                        "code.dream.zchat.mapper.UserContactApplyMapper.getApplyList",
                        Map.of("userId", "TM_OWNER2"))).isEmpty();
                assertThat(applyMapper.getUnreadCountWithCursor("TM_ADMIN", 0L, null).getUnreadCount()).isEqualTo(1);
                assertThat(applyMapper.getUnreadCountWithCursor("TM_OWNER", 0L, null).getUnreadCount()).isEqualTo(1);
                assertThat(applyMapper.getUnreadCountWithCursor("TM_STALE", 0L, null).getUnreadCount()).isZero();
                assertThat(applyMapper.getUnreadCountWithCursor("TM_NORMAL", 0L, null).getUnreadCount()).isZero();
            } finally {
                // 测试数据是用 JDBC 直接插入的，MyBatis 没标记 dirty，必须用连接显式回滚
                conn.rollback();
            }
        }
    }

    private long queryClearTime(Connection conn, String userId, String contactId) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "select clear_time from chat_session_user where user_id = ? and contact_id = ?")) {
            ps.setString(1, userId);
            ps.setString(2, contactId);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getLong(1);
            }
        }
    }

    private void cleanup(Connection conn) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.executeUpdate("delete crf from chat_record_file crf join chat_message cm on cm.message_id = crf.message_id where cm.session_id in ('ts1','tg1','t_deleted','t_cleared')");
            st.executeUpdate("delete from chat_message where session_id in ('ts1','tg1','t_deleted','t_cleared')");
            st.executeUpdate("delete from chat_session_user where user_id in ('T_U1','T_U2') and session_id in ('ts1','tg1','t_deleted','t_cleared')");
            st.executeUpdate("delete from chat_session where session_id in ('ts1','tg1','t_deleted','t_cleared')");
            st.executeUpdate("delete from user_contact where user_id = 'T_U1' and contact_id = 'T_G1'");
            st.executeUpdate("delete from user_contact_apply where receive_user_id = 'T_APPLY_USER'");
            st.executeUpdate("delete from group_admin where group_id in ('TM_G1','TM_G2')");
            st.executeUpdate("delete from user_contact_apply where contact_id in ('TM_G1','TM_G2')");
            st.executeUpdate("delete from user_contact where contact_id in ('TM_G1','TM_G2')");
            st.executeUpdate("delete from group_info where group_id in ('TM_G1','TM_G2')");
        }
    }

    private void setup(Connection conn) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "insert into chat_session_user(user_id, contact_id, session_id, clear_time) values (?, ?, ?, ?)")) {
            ps.setString(1, "T_U1");
            ps.setString(2, "T_U2");
            ps.setString(3, "ts1");
            ps.setLong(4, 0L);
            ps.addBatch();
            ps.setString(1, "T_U1");
            ps.setString(2, "T_G1");
            ps.setString(3, "tg1");
            ps.setLong(4, 0L);
            ps.addBatch();
            // 已清空会话：clear_time = 500
            ps.setString(1, "T_U1");
            ps.setString(2, "T_U3");
            ps.setString(3, "t_cleared");
            ps.setLong(4, 500L);
            ps.addBatch();
            ps.executeBatch();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "insert into chat_session(session_id, last_message, last_receive_time) values (?, ?, ?)")) {
            ps.setString(1, "ts1");
            ps.setString(2, "hi");
            ps.setLong(3, 900L);
            ps.addBatch();
            ps.setString(1, "t_cleared");
            ps.setString(2, "old");
            ps.setLong(3, 300L);
            ps.addBatch();
            ps.executeBatch();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "insert into user_contact(user_id, contact_id, contact_type, status, create_time, update_time) values ('T_U1','T_G1',1,1,500,500)")) {
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "insert into user_contact_apply(apply_user_id, receive_user_id, contact_type, contact_id, status, apply_info, apply_time) values ('T_APPLY_S','T_APPLY_USER',0,'T_APPLY_C',0,'hi',900)")) {
            ps.executeUpdate();
        }
        try (Statement st = conn.createStatement()) {
            st.executeUpdate("insert into group_info(group_id, group_name, group_owner_id, group_notice, join_type, status, create_time) values "
                    + "('TM_G1','tm_group_1','TM_OWNER','',1,0,1),('TM_G2','tm_group_2','TM_OWNER2','',1,1,1)");
            st.executeUpdate("insert into user_contact(user_id, contact_id, contact_type, status, create_time, update_time) values "
                    + "('TM_OWNER','TM_G1',1,1,1,1),('TM_ADMIN','TM_G1',1,1,1,1),"
                    + "('TM_STALE','TM_G1',1,2,1,1),('TM_NORMAL','TM_G1',1,1,1,1),('TM_OWNER2','TM_G2',1,1,1,1)");
            st.executeUpdate("insert into group_admin(group_id, user_id, create_time) values "
                    + "('TM_G1','TM_ADMIN',1),('TM_G1','TM_STALE',1)");
            st.executeUpdate("insert into user_contact_apply(apply_user_id, receive_user_id, contact_type, contact_id, status, apply_info, apply_time) values "
                    + "('TM_A1','TM_OLD_OWNER',1,'TM_G1',0,'join',1000),('TM_A2','TM_OWNER2',1,'TM_G2',0,'join',1000)");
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
            insert(ps, "tg1", 0, "@T_U1 hi", "T_U2", 700, "T_G1", 1, null, 1,
                    "{\"atUserIds\":[\"T_U1\"],\"atNames\":{\"T_U1\":\"u1\"}}");
            insert(ps, "tg1", 0, "@all hi", "T_U2", 800, "T_G1", 1, null, 1, "{\"atAll\":true}");
            insert(ps, "ts1", 1, "recalled", "T_U2", 650, "T_U2", 0, 7005, 2, null);
            insert(ps, "ts1", 0, "hi", "T_U2", 900, "T_U1", 0, null, 1, null);
            insert(ps, "t_deleted", 0, "gone", "T_U2", 900, "T_U1", 0, null, 1, null);
            // 清空时间(500)之前和之后的直连文件、快照文件
            insert(ps, "t_cleared", 1, "before-clear", "T_U2", 300, "T_U1", 0, 7006, 1, null);
            insert(ps, "t_cleared", 1, "after-clear", "T_U2", 600, "T_U1", 0, 7007, 1, null);
            insert(ps, "t_cleared", 8, "[1条聊天记录]", "T_U2", 300, "T_U1", 0, null, 1,
                    "{\"fileAccessVerified\":1,\"messages\":[{\"fileId\":7006}]}");
            insert(ps, "t_cleared", 8, "[1条聊天记录]", "T_U2", 600, "T_U1", 0, null, 1,
                    "{\"fileAccessVerified\":1,\"messages\":[{\"fileId\":7008}]}");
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
            st.executeUpdate("insert into chat_record_file(message_id, file_id) "
                    + "select cm.message_id, jt.file_id from chat_message cm "
                    + "join JSON_TABLE(cm.data, '$.messages[*]' COLUMNS (file_id INT PATH '$.fileId')) jt "
                    + "where cm.session_id = 't_cleared' and cm.message_type = 8 "
                    + "and json_extract(cm.data, '$.fileAccessVerified') = 1");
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
