package code.dream.zchat.controller;

import code.dream.zchat.entity.req.group.UpdateGroupReq;
import code.dream.zchat.entity.res.common.Result;
import code.dream.zchat.entity.res.group.GetGroupSettingsRes;
import code.dream.zchat.service.IGroupService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GroupControllerTest {

    @Mock
    IGroupService groupService;

    GroupController controller;

    @BeforeEach
    void setUp() {
        controller = new GroupController(groupService);
    }

    @Test
    void updateDelegatesToService() {
        UpdateGroupReq req = new UpdateGroupReq();
        req.setGroupName("新群名");

        Result<String> result = controller.update("G1", req);

        assertThat(result).isNotNull();
        verify(groupService).updateGroup("G1", req);
    }

    @Test
    void groupSettingsDelegatesToService() {
        when(groupService.getGroupSettings("G1")).thenReturn(new GetGroupSettingsRes());

        Result<GetGroupSettingsRes> result = controller.getGroupSettings("G1");

        assertThat(result).isNotNull();
        verify(groupService).getGroupSettings("G1");
    }
}
