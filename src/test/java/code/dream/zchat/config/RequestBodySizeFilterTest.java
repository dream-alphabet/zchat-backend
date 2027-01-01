package code.dream.zchat.config;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class RequestBodySizeFilterTest {
    private final RequestBodySizeFilter filter = new RequestBodySizeFilter();

    @Test
    void oversizedJsonRejectedBeforeChain() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/user/login");
        request.setContentType("application/json");
        request.setContent(new byte[2 * 1024 * 1024 + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getContentAsString()).contains("请求内容过大");
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    void smallJsonAndLargeMultipartStillReachController() throws Exception {
        MockHttpServletRequest json = new MockHttpServletRequest("POST", "/user/login");
        json.setContentType("application/json");
        json.setContent("{\"email\":\"a@b.com\"}".getBytes());
        MockHttpServletResponse jsonResponse = new MockHttpServletResponse();
        FilterChain jsonChain = mock(FilterChain.class);

        filter.doFilter(json, jsonResponse, jsonChain);
        verify(jsonChain).doFilter(json, jsonResponse);

        MockHttpServletRequest multipart = new MockHttpServletRequest("POST", "/chat/send");
        multipart.setContentType("multipart/form-data; boundary=x");
        multipart.setContent(new byte[3 * 1024 * 1024]);
        MockHttpServletResponse multipartResponse = new MockHttpServletResponse();
        FilterChain multipartChain = mock(FilterChain.class);

        filter.doFilter(multipart, multipartResponse, multipartChain);
        verify(multipartChain).doFilter(multipart, multipartResponse);
    }

    @Test
    void chunkedJsonWithoutLengthRejected() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/user/login");
        request.setContentType("application/json");
        request.addHeader("Transfer-Encoding", "chunked");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(413);
        verify(chain, never()).doFilter(request, response);
    }
}
