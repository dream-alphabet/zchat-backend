package code.dream.zchat.mapper;

import code.dream.zchat.entity.po.ChatMessage;
import code.dream.zchat.entity.res.chat.ChatMessageRes;
import code.dream.zchat.websocket.entity.UnreadCountDO;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.util.Collection;
import java.util.List;

/**
 * <p>
 * 聊天消息表 Mapper 接口
 * </p>
 *
 * @author dream
 * @since 2026-03-02
 */
public interface ChatMessageMapper extends BaseMapper<ChatMessage> {
    IPage<ChatMessageRes> selectChatMessages(IPage<ChatMessageRes> page, @Param("sessionId") String sessionId,
                                             @Param("maxMessageId") Long maxMessageId, @Param("currUserId") String currUserId,
                                             @Param("minSendTime") Long minSendTime);

    ChatMessageRes selectChatMessageById(@Param("messageId") Long messageId, @Param("currUserId") String currUserId);

    /**
     * 按消息 id 批量查询（含发送人昵称/备注），用于批量收藏
     */
    List<ChatMessageRes> selectChatMessagesByIds(@Param("messageIds") List<Long> messageIds,
                                                 @Param("currUserId") String currUserId);

    /**
     * 按发送者与客户端幂等ID查已落库消息，用于发送重试去重
     */
    @org.apache.ibatis.annotations.Select("select * from chat_message where send_user_id = #{sendUserId} "
            + "and client_msg_id = #{clientMsgId} limit 1")
    ChatMessage selectByClientMsgId(@Param("sendUserId") String sendUserId, @Param("clientMsgId") String clientMsgId);

    @org.apache.ibatis.annotations.Select("select * from chat_message where message_id = #{messageId} for update")
    ChatMessage selectByIdForUpdate(@Param("messageId") Long messageId);

    /**
     * 搜索聊天记录（文本消息和普通文件消息，排除已撤回消息）
     */
    IPage<ChatMessageRes> searchMsgList(IPage<ChatMessageRes> page, @Param("sessionId") String sessionId,
                                        @Param("keyword") String keyword, @Param("status") Integer status,
                                        @Param("currUserId") String currUserId, @Param("minSendTime") Long minSendTime);

    /**
     * 统计比指定消息更新的消息数量（用于计算消息所在页码）
     */
    Integer countMsgAbove(@Param("sessionId") String sessionId, @Param("messageId") Long messageId);

    Integer countMsgAboveSince(@Param("sessionId") String sessionId, @Param("messageId") Long messageId,
                               @Param("minSendTime") Long minSendTime);

    List<UnreadCountDO> getUnreadCountWithCursors(@Param("userId") String userId,
                                                  @Param("lastOffTime") Long lastOffTime,
                                                  @Param("cursors") List<code.dream.zchat.websocket.entity.UnreadCursorDO> cursors);

    @Update("update chat_message set data = #{data} where message_id = #{messageId} and session_id = #{sessionId} "
            + "and message_type in (2, 3)")
    void updateMessageDataInSession(@Param("messageId") Long messageId, @Param("sessionId") String sessionId, @Param("data") String data);

    @Update("update chat_message set data = #{data} where message_id = #{messageId} and session_id = #{sessionId} "
            + "and message_type in (2, 3) and (data is null or json_extract(data, '$.status') is null)")
    int updateMessageDataIfUnfinished(@Param("messageId") Long messageId, @Param("sessionId") String sessionId,
                                      @Param("data") String data);

    /**
     * 当前用户是否能直接访问指定文件（文件消息在其参与的会话里），也用于校验聊天记录快照中的文件来源
     */
    @org.apache.ibatis.annotations.Select("select count(*) from chat_message cm "
            + "join chat_session_user csu on csu.session_id = cm.session_id and csu.user_id = #{userId} "
            + "left join user_contact uc on cm.contact_type = 1 "
            + "and uc.user_id = #{userId} and uc.contact_type = 1 and uc.contact_id = cm.contact_id and uc.status = 1 "
            + "where cm.file_id = #{fileId} and cm.status = 1 "
            + "and (csu.clear_time = 0 or cm.send_time >= csu.clear_time) "
            + "and (cm.contact_type = 0 or (uc.contact_id is not null and cm.send_time >= uc.create_time))")
    int countDirectFileAccess(@Param("fileId") Integer fileId, @Param("userId") String userId);

    /**
     * 批量查询当前用户可直接访问或通过已校验聊天记录快照访问的文件 id 集合（一条 UNION 查询）
     */
    @org.apache.ibatis.annotations.Select("<script>select distinct file_id from ("
            + "select cm.file_id as file_id from chat_message cm "
            + "join chat_session_user csu on csu.session_id = cm.session_id and csu.user_id = #{userId} "
            + "left join user_contact uc on cm.contact_type = 1 "
            + "and uc.user_id = #{userId} and uc.contact_type = 1 and uc.contact_id = cm.contact_id and uc.status = 1 "
            + "where cm.file_id in "
            + "<foreach collection='fileIds' item='fid' open='(' separator=',' close=')'>#{fid}</foreach> "
            + "and cm.status = 1 "
            + "and (csu.clear_time = 0 or cm.send_time >= csu.clear_time) "
            + "and (cm.contact_type = 0 or (uc.contact_id is not null and cm.send_time >= uc.create_time)) "
            + "union "
            + "select crf.file_id as file_id from chat_record_file crf "
            + "join chat_message cm on cm.message_id = crf.message_id "
            + "join chat_session_user csu on csu.session_id = cm.session_id and csu.user_id = #{userId} "
            + "left join user_contact uc on cm.contact_type = 1 "
            + "and uc.user_id = #{userId} and uc.contact_type = 1 and uc.contact_id = cm.contact_id and uc.status = 1 "
            + "where crf.file_id in "
            + "<foreach collection='fileIds' item='fid' open='(' separator=',' close=')'>#{fid}</foreach> "
            + "and cm.message_type = 8 and cm.status = 1 "
            + "and json_extract(cm.data, '$.fileAccessVerified') = 1 "
            + "and (csu.clear_time = 0 or cm.send_time >= csu.clear_time) "
            + "and (cm.contact_type = 0 or (uc.contact_id is not null and cm.send_time >= uc.create_time))"
            + ") t</script>")
    List<Integer> selectAccessibleFileIds(@Param("fileIds") Collection<Integer> fileIds,
                                          @Param("userId") String userId);

    /**
     * 当前用户是否能通过已校验的聊天记录快照访问文件；关系表只写入服务端校验过的快照文件
     */
    @org.apache.ibatis.annotations.Select("select count(*) from chat_record_file crf "
            + "join chat_message cm on cm.message_id = crf.message_id "
            + "join chat_session_user csu on csu.session_id = cm.session_id and csu.user_id = #{userId} "
            + "left join user_contact uc on cm.contact_type = 1 "
            + "and uc.user_id = #{userId} and uc.contact_type = 1 and uc.contact_id = cm.contact_id and uc.status = 1 "
            + "where crf.file_id = #{fileId} and cm.message_type = 8 and cm.status = 1 "
            + "and json_extract(cm.data, '$.fileAccessVerified') = 1 "
            + "and (csu.clear_time = 0 or cm.send_time >= csu.clear_time) "
            + "and (cm.contact_type = 0 or (uc.contact_id is not null and cm.send_time >= uc.create_time))")
    int countSnapshotFileAccess(@Param("fileId") Integer fileId, @Param("userId") String userId);

    @org.apache.ibatis.annotations.Insert("insert into chat_record_file(message_id, file_id) values (#{messageId}, #{fileId})")
    void insertRecordFile(@Param("messageId") Long messageId, @Param("fileId") Integer fileId);

    @org.apache.ibatis.annotations.Select("select file_id from chat_record_file where message_id = #{messageId}")
    List<Integer> selectRecordFileIds(@Param("messageId") Long messageId);

    @org.apache.ibatis.annotations.Select("<script>select message_id, file_id from chat_record_file where message_id in "
            + "<foreach collection='messageIds' item='id' open='(' separator=',' close=')'>#{id}</foreach></script>")
    List<code.dream.zchat.entity.po.ChatRecordFile> selectRecordFilesByMessageIds(
            @Param("messageIds") Collection<Long> messageIds);

    @Delete("delete from chat_record_file where message_id = #{messageId}")
    void deleteRecordFileByMessageId(@Param("messageId") Long messageId);

    // 原消息撤回后收藏失效，移除收藏快照的文件关系，让孤儿清理能回收文件
    @Delete("delete cff from chat_favorite_file cff join chat_favorite f on f.id = cff.favorite_id "
            + "where f.message_id = #{messageId}")
    void deleteFavoriteFilesByMessageId(@Param("messageId") Long messageId);


}
