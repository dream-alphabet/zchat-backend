package code.dream.zchat.entity.dto;

import lombok.Data;

@Data
public class SendMessageDto {
    private String sendUserId;
    private String receiveUserId;
    private String message;
}
