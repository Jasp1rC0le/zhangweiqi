package com.campusai.timetable;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import java.net.*;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
class SchoolAcademicClientTest {
 @Test void signatureAndFormPreserveBase64PlusAndUnicode()throws Exception{String password="??>中文+&=",encoded=Base64.getEncoder().encodeToString(password.getBytes(StandardCharsets.UTF_8));assertTrue(encoded.contains("+"));String body=SchoolAcademicClient.form(Map.of("user_code","2026_1","passwd",encoded),"secret",1000,7);var values=new TreeMap<String,String>();for(String part:body.split("&")){String[] p=part.split("=",2);values.put(URLDecoder.decode(p[0],StandardCharsets.UTF_8),URLDecoder.decode(p[1],StandardCharsets.UTF_8));}assertEquals(encoded,values.get("passwd"));assertEquals(password,new String(Base64.getDecoder().decode(values.get("passwd")),StandardCharsets.UTF_8));assertEquals(HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("MD5").digest(("secret|"+encoded+"|2026_1|1000|7").getBytes(StandardCharsets.UTF_8))),values.get("sign"));}
 @Test void httpDecodesUtf8RefusesRedirectAndDoesNotEchoRemoteSecrets()throws Exception{var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);var hits=new AtomicInteger();var mode=new AtomicInteger();server.createContext("/login",e->{hits.incrementAndGet();e.getRequestBody().readAllBytes();if(mode.get()==1){e.getResponseHeaders().set("Location","/unexpected");e.sendResponseHeaders(302,-1);e.close();return;}byte[] body=(mode.get()==2?"{\"err_code\":\"bad\",\"err_msg\":\"internal-secret\"}":"{\"err_code\":\"00000\",\"business_data\":\""+Base64.getEncoder().encodeToString("{\"name\":\"中文\"}".getBytes(StandardCharsets.UTF_8))+"\"}").getBytes(StandardCharsets.UTF_8);e.sendResponseHeaders(200,body.length);e.getResponseBody().write(body);e.close();});server.start();try{var c=new SchoolAcademicClient(new ObjectMapper(),HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build(),URI.create("http://127.0.0.1:"+server.getAddress().getPort()),"synthetic-signing-key");assertEquals("中文",c.login("synthetic","password").path("name").asText());mode.set(1);assertEquals(502,assertThrows(ResponseStatusException.class,()->c.login("synthetic","password")).getStatusCode().value());mode.set(2);assertFalse(assertThrows(ResponseStatusException.class,()->c.login("synthetic","password")).getReason().contains("internal-secret"));assertEquals(3,hits.get());assertThrows(IllegalArgumentException.class,()->c.call("/admin",Map.of(),"secret","token"));}finally{server.stop(0);}}
 @Test void explicitEmptyWeekIsAcceptedButMissingSemesterAndOversizeBodiesAreRejected()throws Exception{
  var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);var large=new java.util.concurrent.atomic.AtomicBoolean();
  server.createContext("/",e->{e.getRequestBody().readAllBytes();byte[] body=large.get()?new byte[1048600]:"{\"err_code\":\"00000\",\"business_data\":null}".getBytes(StandardCharsets.UTF_8);e.sendResponseHeaders(200,body.length);try{e.getResponseBody().write(body);}catch(java.io.IOException closedAfterLimit){}e.close();});server.start();
  try{var c=new SchoolAcademicClient(new ObjectMapper(),HttpClient.newHttpClient(),URI.create("http://127.0.0.1:"+server.getAddress().getPort()),"synthetic-signing-key");assertTrue(c.call("/student/course/schedule/get-course-tables",Map.of("token","synthetic"),"synthetic","synthetic").isEmpty());assertEquals(422,assertThrows(ResponseStatusException.class,()->c.call("/common/get-semester",Map.of("token","synthetic"),"synthetic","synthetic")).getStatusCode().value());large.set(true);assertEquals(502,assertThrows(ResponseStatusException.class,()->c.login("synthetic","synthetic")).getStatusCode().value());}finally{server.stop(0);}
 }

}
