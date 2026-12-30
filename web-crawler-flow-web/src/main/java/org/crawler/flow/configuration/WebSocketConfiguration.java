package org.crawler.flow.configuration;

import org.crawler.flow.core.Crawler;
import org.crawler.flow.websocket.WebSocketEditorServer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.server.standard.ServerEndpointExporter;

/**
 * 配置WebSocket
 * @author Administrator
 *
 */
@Configuration
public class WebSocketConfiguration {
    @Autowired
    public void setSessionIdentity(org.crawler.flow.security.SessionIdentity identities){WebSocketEditorServer.identities=identities;}
    @Autowired
    public void setPermissions(org.crawler.flow.core.service.WorkspacePolicy permissions){WebSocketEditorServer.permissions=permissions;}
    @Autowired
    public void setSourceBoundary(org.crawler.flow.core.service.FlowDataSourceBoundary boundary){WebSocketEditorServer.sourceBoundary=boundary;}
    @Autowired
    public void setEditorAuth(@org.springframework.beans.factory.annotation.Value("${crawler.auth.enabled:true}") boolean enabled){WebSocketEditorServer.authEnabled=enabled;}

	@Bean
	public ServerEndpointExporter endpointExporter(){
		return new ServerEndpointExporter();
	}

	@Autowired
	public void setCrawler(Crawler crawler) {
		WebSocketEditorServer.crawler = crawler;
	}

}
