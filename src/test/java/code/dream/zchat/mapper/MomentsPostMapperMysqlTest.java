package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.MomentsComment;
import code.dream.zchat.entity.res.moments.MomentsTimelineRes;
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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

// 仅在提供 ZCHAT_MYSQL_TEST_URL 时跑真实 MySQL（默认 mvn test 跳过），所有数据在事务里回滚
@EnabledIfEnvironmentVariable(named = "ZCHAT_MYSQL_TEST_URL", matches = ".+")
class MomentsPostMapperMysqlTest {

    @Test
    void timelineVisibilitySqlWorksOnRealMysql() throws Exception {
        PooledDataSource dataSource = new PooledDataSource(
                "com.mysql.cj.jdbc.Driver",
                System.getenv("ZCHAT_MYSQL_TEST_URL"),
                System.getenv().getOrDefault("ZCHAT_MYSQL_TEST_USER", "root"),
                System.getenv().getOrDefault("ZCHAT_MYSQL_TEST_PASSWORD", ""));
        Configuration configuration = new Configuration(
                new Environment("test", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        try (InputStream in = Resources.getResourceAsStream("mapper/MomentsPostMapper.xml")) {
            new XMLMapperBuilder(in, configuration, "mapper/MomentsPostMapper.xml",
                    configuration.getSqlFragments()).parse();
        }
        configuration.addMapper(MomentsCommentMapper.class);
        configuration.addMapper(UserContactMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);

        try (SqlSession session = factory.openSession(false)) {
            Connection conn = session.getConnection();
            // 清理测试前缀数据并提交，避免上次失败残留；测试数据本身在事务里回滚
            conn.setAutoCommit(true);
            cleanup(conn);
            conn.setAutoCommit(false);
            try {
                setup(conn);

                MomentsPostMapper mapper = session.getMapper(MomentsPostMapper.class);
                // 公开/部分可见/不给谁看/私密/非好友/仅聊天好友/本人动态按可见性过滤
                List<String> contents = mapper.getTimeline("T_MP_V1", 0, 50).stream()
                        .map(MomentsTimelineRes::getContent)
                        .toList();
                assertThat(contents).containsExactlyInAnyOrder(
                        "public-friend", "partial-include", "exclude-other", "self-post");
                assertThat(mapper.getTimelineCount("T_MP_V1")).isEqualTo(4);

                // 指定用户动态只按可见性过滤（自己看自己能看到全部未删除）
                assertThat(mapper.getUserTimeline("T_MP_A1", "T_MP_A1", 0, 50)).hasSize(6);
                assertThat(mapper.getUserTimeline("T_MP_A1", "T_MP_V1", 0, 50).stream()
                        .map(MomentsTimelineRes::getContent).toList())
                        .containsExactlyInAnyOrder("public-friend", "partial-include", "exclude-other");

                // 未读计数排除自己的动态并应用可见性
                assertThat(mapper.getUnreadCount("T_MP_V1", 0L)).isEqualTo(3);

                // 朋友圈文件鉴权：好友 + 可见性 + 反向仅聊天过滤，作者可看自己的私密动态
                assertThat(mapper.countAccessibleMomentsFile(990001, "T_MP_V1")).isEqualTo(1);
                assertThat(mapper.countAccessibleMomentsFile(990002, "T_MP_V1")).isZero();
                assertThat(mapper.countAccessibleMomentsFile(990003, "T_MP_V1")).isZero();
                assertThat(mapper.countAccessibleMomentsFile(990004, "T_MP_V1")).isZero();
                assertThat(mapper.countAccessibleMomentsFile(990005, "T_MP_V1")).isEqualTo(1);
                assertThat(mapper.countAccessibleMomentsFile(990006, "T_MP_V1")).isEqualTo(1);
                assertThat(mapper.countAccessibleMomentsFile(990006, "T_MP_A2")).isZero();
                assertThat(mapper.countAccessibleMomentsFile(990001, "T_MP_NF")).isZero();
                assertThat(mapper.countAccessibleMomentsFile(990001, "T_MP_A1")).isEqualTo(1);

                // 锁定读按 id 返回动态
                try (PreparedStatement ps = conn.prepareStatement(
                        "select id from moments_post where user_id = 'T_MP_A1' and content = 'public-friend'");
                     java.sql.ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(mapper.selectByIdForUpdate(rs.getInt(1)).getContent()).isEqualTo("public-friend");
                }

                // 评论锁定读能按 id 取到评论，且确实锁住了行（第二个连接 nowait 会立刻失败）
                try (PreparedStatement insert = conn.prepareStatement(
                        "insert into moments_comment(post_id, user_id, content, status) "
                                + "select id, 'T_MP_A1', 'lock-comment', 0 from moments_post "
                                + "where user_id = 'T_MP_A1' and content = 'public-friend'")) {
                    assertThat(insert.executeUpdate()).isEqualTo(1);
                }
                int commentId;
                try (Statement findComment = conn.createStatement();
                     java.sql.ResultSet rs = findComment.executeQuery(
                             "select id from moments_comment where content = 'lock-comment'")) {
                    assertThat(rs.next()).isTrue();
                    commentId = rs.getInt(1);
                }
                MomentsCommentMapper commentMapper = session.getMapper(MomentsCommentMapper.class);
                MomentsComment comment = commentMapper.selectByIdForUpdate(commentId);
                assertThat(comment).isNotNull();
                assertThat(comment.getContent()).isEqualTo("lock-comment");
                boolean blocked;
                try (Connection other = dataSource.getConnection();
                     PreparedStatement lockAgain = other.prepareStatement(
                             "select id from moments_comment where id = ? for update nowait")) {
                    lockAgain.setInt(1, commentId);
                    try (java.sql.ResultSet otherRs = lockAgain.executeQuery()) {
                        blocked = false;
                    } catch (java.sql.SQLException e) {
                        blocked = true;
                    }
                }
                assertThat(blocked).isTrue();

                // 头像更新定向推送的关联用户查询：好友 + 同群成员
                UserContactMapper contactMapper = session.getMapper(UserContactMapper.class);
                assertThat(contactMapper.getRelatedUserIds("T_MP_V1"))
                        .containsExactlyInAnyOrder("T_MP_A1", "T_MP_A2", "T_MP_ONLY");
            } finally {
                // 测试数据是用 JDBC 直接插入的，MyBatis 没标记 dirty，必须用连接显式回滚
                conn.rollback();
            }
        }
    }

    // 真实 MySQL 双连接验证评论删除的加锁顺序：先锁评论行再锁动态行。
    // 等待动态锁期间并发提交的子回复必须在后续快照读里可见，并被一并软删除。
    @Test
    void deleteCommentWaitsForPostLockAndSeesReplyCommittedWhileWaiting() throws Exception {
        PooledDataSource dataSource = new PooledDataSource(
                "com.mysql.cj.jdbc.Driver",
                System.getenv("ZCHAT_MYSQL_TEST_URL"),
                System.getenv().getOrDefault("ZCHAT_MYSQL_TEST_USER", "root"),
                System.getenv().getOrDefault("ZCHAT_MYSQL_TEST_PASSWORD", ""));
        try (Connection setupConn = dataSource.getConnection()) {
            setupConn.setAutoCommit(true);
            cleanup(setupConn);
            setup(setupConn);
            try (PreparedStatement ps = setupConn.prepareStatement(
                    "insert into moments_comment(post_id, user_id, content, status) "
                            + "select id, 'T_MP_A1', 'to-delete', 0 from moments_post "
                            + "where user_id = 'T_MP_A1' and content = 'public-friend'")) {
                assertThat(ps.executeUpdate()).isEqualTo(1);
            }
        }
        try {
            int postId;
            int commentId;
            try (Connection c = dataSource.getConnection()) {
                try (Statement st = c.createStatement();
                     java.sql.ResultSet rs = st.executeQuery(
                             "select id from moments_post where user_id = 'T_MP_A1' and content = 'public-friend'")) {
                    assertThat(rs.next()).isTrue();
                    postId = rs.getInt(1);
                }
                try (Statement st = c.createStatement();
                     java.sql.ResultSet rs = st.executeQuery(
                             "select id from moments_comment where content = 'to-delete'")) {
                    assertThat(rs.next()).isTrue();
                    commentId = rs.getInt(1);
                }
            }
            CountDownLatch replyWritten = new CountDownLatch(1);
            CountDownLatch deleteWaiting = new CountDownLatch(1);
            CountDownLatch replyCommitted = new CountDownLatch(1);
            AtomicInteger deleterConnectionId = new AtomicInteger(-1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<Boolean> replyWriter = pool.submit(() -> {
                    try (Connection c = dataSource.getConnection()) {
                        c.setAutoCommit(false);
                        lockRow(c, "moments_post", postId);
                        try (PreparedStatement insert = c.prepareStatement(
                                "insert into moments_comment(post_id, user_id, parent_id, content, status) "
                                        + "values (?, 'T_MP_V1', ?, 'late-reply', 0)")) {
                            insert.setInt(1, postId);
                            insert.setInt(2, commentId);
                            insert.executeUpdate();
                        }
                        replyWritten.countDown();
                        assertThat(replyCommitted.await(5, TimeUnit.SECONDS)).isTrue();
                        c.commit();
                        return true;
                    }
                });
                // 与 deleteComment 相同顺序：先锁评论行，再等/锁动态行，最后用快照查出待软删除的评论 id
                Future<int[]> deleter = pool.submit(() -> {
                    try (Connection c = dataSource.getConnection()) {
                        c.setAutoCommit(false);
                        try (Statement idStatement = c.createStatement();
                             java.sql.ResultSet idRs = idStatement.executeQuery("select connection_id()")) {
                            assertThat(idRs.next()).isTrue();
                            deleterConnectionId.set(idRs.getInt(1));
                        }
                        lockRow(c, "moments_comment", commentId);
                        assertThat(replyWritten.await(5, TimeUnit.SECONDS)).isTrue();
                        deleteWaiting.countDown();
                        lockRow(c, "moments_post", postId);
                        List<Integer> idsToDelete = new ArrayList<>();
                        idsToDelete.add(commentId);
                        try (PreparedStatement list = c.prepareStatement(
                                "select id from moments_comment where parent_id = ? and status = 0")) {
                            list.setInt(1, commentId);
                            try (java.sql.ResultSet rs = list.executeQuery()) {
                                while (rs.next()) {
                                    idsToDelete.add(rs.getInt(1));
                                }
                            }
                        }
                        int updated = 0;
                        try (PreparedStatement softDelete = c.prepareStatement(
                                "update moments_comment set status = -1 where id = ?")) {
                            for (Integer id : idsToDelete) {
                                softDelete.setInt(1, id);
                                updated += softDelete.executeUpdate();
                            }
                        }
                        c.rollback();
                        return new int[]{updated, idsToDelete.size()};
                    }
                });
                assertThat(deleteWaiting.await(5, TimeUnit.SECONDS)).isTrue();
                // 轮询确认删除连接确实阻塞在动态行锁上，再提交回复
                boolean waitObserved = false;
                long deadline = System.currentTimeMillis() + 5000;
                try (Connection watcher = dataSource.getConnection()) {
                    while (System.currentTimeMillis() < deadline) {
                        try (PreparedStatement ps = watcher.prepareStatement(
                                "select count(*) from performance_schema.data_lock_waits w "
                                        + "join performance_schema.threads t on t.THREAD_ID = w.REQUESTING_THREAD_ID "
                                        + "where t.PROCESSLIST_ID = ?")) {
                            ps.setInt(1, deleterConnectionId.get());
                            try (java.sql.ResultSet rs = ps.executeQuery()) {
                                if (rs.next() && rs.getInt(1) > 0) {
                                    waitObserved = true;
                                    break;
                                }
                            }
                        }
                        Thread.sleep(20);
                    }
                }
                assertThat(waitObserved).isTrue();
                replyCommitted.countDown();
                int[] result = deleter.get(10, TimeUnit.SECONDS);
                assertThat(result[0]).isEqualTo(2);
                assertThat(result[1]).isEqualTo(2);
                assertThat(replyWriter.get(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                pool.shutdownNow();
            }
        } finally {
            try (Connection cleanupConn = dataSource.getConnection()) {
                cleanupConn.setAutoCommit(true);
                cleanup(cleanupConn);
            }
        }
    }

    private void lockRow(Connection conn, String table, int id) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "select id from " + table + " where id = ? for update")) {
            ps.setInt(1, id);
            try (java.sql.ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
            }
        }
    }

    private void cleanup(Connection conn) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.executeUpdate("delete mm from moments_media mm join moments_post mp on mm.post_id = mp.id "
                    + "where mp.user_id like 'T_MP_%'");
            st.executeUpdate("delete mc from moments_comment mc join moments_post mp on mc.post_id = mp.id "
                    + "where mp.user_id like 'T_MP_%'");
            st.executeUpdate("delete from moments_media where file_id between 990001 and 990006");
            st.executeUpdate("delete from moments_post where user_id like 'T_MP_%'");
            st.executeUpdate("delete from user_contact where user_id like 'T_MP_%' or contact_id like 'T_MP_%'");
            st.executeUpdate("delete from user where user_id like 'T_MP_%'");
        }
    }

    private void setup(Connection conn) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "insert into user(user_id, email, nickname, password, join_type, create_time) values (?, ?, ?, 'x', 1, 1)")) {
            for (String id : new String[]{"T_MP_V1", "T_MP_A1", "T_MP_A2", "T_MP_ONLY", "T_MP_NF"}) {
                ps.setString(1, id);
                ps.setString(2, id.toLowerCase() + "@test.local");
                ps.setString(3, id);
                ps.addBatch();
            }
            ps.executeBatch();
        }
        // V1 与 A1/A2/ONLY 是好友，其中 ONLY 反向设置了仅聊天
        try (PreparedStatement ps = conn.prepareStatement(
                "insert into user_contact(user_id, contact_id, contact_type, status, permission, create_time, update_time) "
                        + "values (?, ?, 0, 1, ?, 1, 1)")) {
            contact(ps, "T_MP_V1", "T_MP_A1", 0);
            contact(ps, "T_MP_A1", "T_MP_V1", 0);
            contact(ps, "T_MP_V1", "T_MP_A2", 0);
            contact(ps, "T_MP_A2", "T_MP_V1", 0);
            contact(ps, "T_MP_V1", "T_MP_ONLY", 0);
            contact(ps, "T_MP_ONLY", "T_MP_V1", 1);
            ps.executeBatch();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "insert into moments_post(user_id, content, visible_type, visible_users, status, create_time) "
                        + "values (?, ?, ?, ?, 0, now(3))")) {
            post(ps, "T_MP_V1", "self-post", 1, null);
            post(ps, "T_MP_A1", "public-friend", 0, null);
            post(ps, "T_MP_A1", "private-friend", 1, null);
            post(ps, "T_MP_A1", "partial-include", 2, "[\"T_MP_V1\"]");
            post(ps, "T_MP_A1", "partial-other", 2, "[\"T_MP_A2\"]");
            post(ps, "T_MP_A1", "exclude-other", 3, "[\"T_MP_A2\"]");
            post(ps, "T_MP_A1", "exclude-viewer", 3, "[\"T_MP_V1\"]");
            post(ps, "T_MP_NF", "public-stranger", 0, null);
            post(ps, "T_MP_ONLY", "only-chat-friend", 0, null);
            ps.executeBatch();
        }
        // 朋友圈媒体：990001 公开好友、990002 私密、990003 不给看、990004 仅聊天好友、990005 自己私密、990006 部分可见
        try (PreparedStatement ps = conn.prepareStatement(
                "insert into moments_media(post_id, user_id, media_type, file_id, file_name, sort_order) "
                        + "select id, user_id, 1, ?, 'a.jpg', 0 from moments_post where user_id = ? and content = ?")) {
            media(ps, 990001, "T_MP_A1", "public-friend");
            media(ps, 990002, "T_MP_A1", "private-friend");
            media(ps, 990003, "T_MP_A1", "exclude-viewer");
            media(ps, 990004, "T_MP_ONLY", "only-chat-friend");
            media(ps, 990005, "T_MP_V1", "self-post");
            media(ps, 990006, "T_MP_A1", "partial-include");
            ps.executeBatch();
        }
    }

    private void media(PreparedStatement ps, int fileId, String userId, String content) throws Exception {
        ps.setInt(1, fileId);
        ps.setString(2, userId);
        ps.setString(3, content);
        ps.addBatch();
    }

    private void contact(PreparedStatement ps, String userId, String contactId, int permission) throws Exception {
        ps.setString(1, userId);
        ps.setString(2, contactId);
        ps.setInt(3, permission);
        ps.addBatch();
    }

    private void post(PreparedStatement ps, String userId, String content, int visibleType, String visibleUsers)
            throws Exception {
        ps.setString(1, userId);
        ps.setString(2, content);
        ps.setInt(3, visibleType);
        ps.setString(4, visibleUsers);
        ps.addBatch();
    }
}
