package com.campusai.config;

import com.campusai.security.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.handler.MappedInterceptor;
import org.springframework.web.util.UrlPathHelper;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class TeachingActivationRoutesTest {
 static class Routes extends InterceptorRegistry {List<Object> values(){return getInterceptors();}}
 @Test void onlyTheTwoOpaqueActivationActionsArePublicAndAllAdministrativeActionsKeepJwt(){
  var jwt=mock(JwtInterceptor.class);var config=new WebConfig(jwt,"http://localhost:5173",new MockEnvironment(),false,mock(PublicWriteThrottle.class),mock(TeachingRequestGate.class));var routes=new Routes();config.addInterceptors(routes);
  var protectedRoutes=routes.values().stream().filter(MappedInterceptor.class::isInstance).map(MappedInterceptor.class::cast).filter(route->route.getInterceptor()==jwt).findFirst().orElseThrow();
  for(String path:List.of("/api/auth/teacher-activation/preview","/api/auth/teacher-activation/activate"))assertFalse(matches(protectedRoutes,path));
  for(String path:List.of("/api/admin/teaching/teacher-activation/preview","/api/admin/teaching/teacher-activation/provision","/api/admin/teaching/teacher-activation/10/issue","/api/auth/teacher-activation/activate/extra","/api/auth/teacher-activation","/api/teaching/lessons"))assertTrue(matches(protectedRoutes,path),path);
 }
 private boolean matches(MappedInterceptor interceptor,String path){var request=new MockHttpServletRequest("POST",path);UrlPathHelper.defaultInstance.resolveAndCacheLookupPath(request);return interceptor.matches(request);}
}
