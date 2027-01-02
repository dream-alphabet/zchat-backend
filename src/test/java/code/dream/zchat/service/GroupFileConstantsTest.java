package code.dream.zchat.service;

import code.dream.zchat.constants.Constants;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GroupFileConstantsTest {
    @Test
    void groupFileConstantsHaveExactValues() {
        assertEquals("group_files", Constants.GROUP_FILE_FOLDER);
        assertEquals("group_upload_temp", Constants.GROUP_UPLOAD_TEMP_FOLDER);
        assertEquals(2 * 1024 * 1024, Constants.GROUP_FILE_CHUNK_BYTES);
        assertEquals(2L * 1024 * 1024 * 1024, Constants.GROUP_FILE_QUOTA_BYTES);
        assertEquals(24L * 60 * 60 * 1000, Constants.GROUP_FILE_UPLOAD_EXPIRE_MS);
    }
}
