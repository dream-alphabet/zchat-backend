package code.dream.zchat.mapper;

import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.Connection;
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// 仅在提供 ZCHAT_MYSQL_TEST_URL 时跑真实 MySQL（默认 mvn test 跳过），所有数据在事务里回滚
@EnabledIfEnvironmentVariable(named = "ZCHAT_MYSQL_TEST_URL", matches = ".+")
class GroupAdminMapperMysqlTest {
    private static final String GROUP_ID = "T_ADMIN_G";

    @Test
    void activeAdminQueriesFilterRemovedMembersAndKeepCreateTimeOrder() throws Exception {
        PooledDataSource dataSource = new PooledDataSource(
                "com.mysql.cj.jdbc.Driver",
                System.getenv("ZCHAT_MYSQL_TEST_URL"),
                System.getenv().getOrDefault("ZCHAT_MYSQL_TEST_USER", "root"),
                System.getenv().getOrDefault("ZCHAT_MYSQL_TEST_PASSWORD", ""));
        Configuration configuration = new Configuration(
                new Environment("test", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(GroupAdminMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);

        try (SqlSession session = factory.openSession(false)) {
            Connection conn = session.getConnection();
            conn.setAutoCommit(true);
            cleanup(conn);
            conn.setAutoCommit(false);
            try {
                setup(conn);
                GroupAdminMapper mapper = session.getMapper(GroupAdminMapper.class);
                List<String> expected = List.of("TA_ADMIN_2", "TA_ADMIN_1");
                assertThat(mapper.selectActiveAdminIds(GROUP_ID)).isEqualTo(expected);
                assertThat(mapper.selectActiveAdminIdsForShare(GROUP_ID)).isEqualTo(expected);
            } finally {
                conn.rollback();
            }
        }
    }

    private void cleanup(Connection conn) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.executeUpdate("delete from group_admin where group_id = '" + GROUP_ID + "'");
            st.executeUpdate("delete from user_contact where contact_id = '" + GROUP_ID + "'");
        }
    }

    private void setup(Connection conn) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.executeUpdate("insert into group_admin(group_id, user_id, create_time) values "
                    + "('" + GROUP_ID + "','TA_ADMIN_1',200),"
                    + "('" + GROUP_ID + "','TA_ADMIN_2',100),"
                    + "('" + GROUP_ID + "','TA_STALE',50),"
                    + "('" + GROUP_ID + "','TA_NO_MEMBER',60)");
            st.executeUpdate("insert into user_contact(user_id, contact_id, contact_type, status, create_time, update_time) values "
                    + "('TA_ADMIN_1','" + GROUP_ID + "',1,1,1,1),"
                    + "('TA_ADMIN_2','" + GROUP_ID + "',1,1,1,1),"
                    + "('TA_STALE','" + GROUP_ID + "',1,2,1,1)");
        }
    }
}
