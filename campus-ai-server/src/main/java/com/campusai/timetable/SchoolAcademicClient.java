package com.campusai.timetable;

import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.nio.ByteBuffer;
import java.io.ByteArrayOutputStream;

/** School protocol adapter. The endpoint is fixed; credentials live only in the active request. */
@Component
public class SchoolAcademicClient {
    static final String BASE = "https://zdjw.tsguas.edu.cn/app-ws/ws/app-service";
    private final ObjectMapper json;
    private final HttpClient http;
    private final URI base;
    private final String loginSecret;
    @Autowired public SchoolAcademicClient(ObjectMapper json,@Value("${SCHOOL_ACADEMIC_SIGNING_SECRET:}")String loginSecret) {
        this(json,HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).followRedirects(HttpClient.Redirect.NEVER).build(),URI.create(BASE),loginSecret);
    }
    SchoolAcademicClient(ObjectMapper json,HttpClient http,URI base,String loginSecret) { this.json=json;this.http=http;this.base=base;this.loginSecret=loginSecret; }
    static String form(Map<String,String> values,String secret,long timestamp,int random) {
        var sorted=new TreeMap<>(values);
        String text=secret+"|"+String.join("|",sorted.values())+"|"+timestamp+"|"+random;
        try { sorted.put("sign",HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("MD5").digest(text.getBytes(StandardCharsets.UTF_8)))); }
        catch(java.security.NoSuchAlgorithmException failure) { throw new IllegalStateException("MD5 provider unavailable"); }
        sorted.put("timestamp",String.valueOf(timestamp));sorted.put("random",String.valueOf(random));
        return sorted.entrySet().stream().map(e->URLEncoder.encode(e.getKey(),StandardCharsets.UTF_8)+"="+URLEncoder.encode(e.getValue(),StandardCharsets.UTF_8)).collect(java.util.stream.Collectors.joining("&"));
    }
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result=new CompletableFuture<>();private final ByteArrayOutputStream bytes=new ByteArrayOutputStream();private Flow.Subscription subscription;
        public CompletionStage<byte[]> getBody(){return result;}
        public void onSubscribe(Flow.Subscription value){subscription=value;value.request(1);}
        public void onNext(List<ByteBuffer> buffers){
            for(var buffer:buffers){if(bytes.size()+buffer.remaining()>1048576){subscription.cancel();result.completeExceptionally(new java.io.IOException("School response limit"));return;}byte[] part=new byte[buffer.remaining()];buffer.get(part);bytes.writeBytes(part);}
            subscription.request(1);
        }
        public void onError(Throwable failure){result.completeExceptionally(failure);}
        public void onComplete(){result.complete(bytes.toByteArray());}
    }
    JsonNode login(String username,String password) {
        if(loginSecret==null||loginSecret.isBlank())throw invalid("教务连接尚未配置，请联系管理员");
        return call("/login",Map.of("user_code",username,"passwd",Base64.getEncoder().encodeToString(password.getBytes(StandardCharsets.UTF_8))),loginSecret,"");
    }
    private static final Set<String> ALLOWED_PATHS = Set.of(
            "/login",
            "/common/get-semester",
            "/common/base/info/campus/search",
            "/room/borrow/campus/building/search",
            "/room/borrow/room/search",
            "/room/borrow/occupancy/search",
            "/student/course/schedule/get-course-tables",
            "/student/course/schedule/get-unscheduled-lessons",
            "/student/user/detail",
            "/student/user/get-base-info",
            "/student/exam/schedule/lesson/get-exam-tasks",
            "/student/exam/grade/get-grades",
            "/student/other/exam/grade",
            "/student/other/exam/signed-up",
            "/student/early-warning/get-std-early-warning",
            "/student/textbook/order/search",
            "/student/course/plan/my-plan"
    );
    private static final Set<String> EMPTY_ARRAY_PATHS = Set.of(
            "/common/base/info/campus/search",
            "/room/borrow/campus/building/search",
            "/room/borrow/room/search",
            "/room/borrow/occupancy/search",
            "/student/course/schedule/get-course-tables",
            "/student/course/schedule/get-unscheduled-lessons",
            "/student/exam/schedule/lesson/get-exam-tasks",
            "/student/other/exam/grade",
            "/student/other/exam/signed-up",
            "/student/early-warning/get-std-early-warning",
            "/student/textbook/order/search"
    );
    private static final Set<String> EMPTY_OBJECT_PATHS = Set.of(
            "/student/exam/grade/get-grades",
            "/student/user/get-base-info",
            "/student/course/plan/my-plan"
    );

    JsonNode call(String path,Map<String,String> params,String secret,String token) {
        if(!ALLOWED_PATHS.contains(path))throw new IllegalArgumentException("Unsupported school operation");
        if(secret==null||secret.isBlank()||secret.length()>1024||token==null||token.length()>4096)throw invalid("教务登录回执不完整，请重试");
        try {
            var request=HttpRequest.newBuilder(URI.create(base.toString()+path)).timeout(Duration.ofSeconds(8))
                .header("Content-Type","application/x-www-form-urlencoded;charset=UTF-8").header("Accept","application/json")
                .header("token",token).POST(HttpRequest.BodyPublishers.ofString(form(params,secret,System.currentTimeMillis(),java.util.concurrent.ThreadLocalRandom.current().nextInt(100000)))).build();
            var pending=http.sendAsync(request,info->new LimitedBody());
            HttpResponse<byte[]> response;
            try{response=pending.get(8,TimeUnit.SECONDS);}catch(Exception failure){pending.cancel(true);throw failure;}
            byte[] body=response.body();
            if(response.statusCode()!=200||body.length>1048576)throw unavailable();
            var envelope=json.readTree(body);
            if(envelope==null||!envelope.isObject())throw unavailable();
            String code=envelope.path("err_code").asText();
            if(!"00000".equals(code)) {
                String reason=envelope.path("err_msg").asText("");
                if(path.equals("/login")&&(reason.contains("密码")||reason.contains("账号")||reason.contains("用户")||reason.toLowerCase(Locale.ROOT).contains("password")))throw invalid("教务账号或密码错误，请核对后重试");
                if(reason.contains("验证码"))throw invalid("教务要求验证码，请先在教务官网完成验证后重试");
                if(reason.toLowerCase(Locale.ROOT).contains("token")||reason.contains("登录失效"))throw invalid("教务登录已失效，请重新连接");
                throw unavailable();
            }
            var business=envelope.get("business_data");
            if(business==null||business.isNull()||business.isTextual()&&business.asText().isBlank()){
                if(EMPTY_ARRAY_PATHS.contains(path))return json.createArrayNode();
                if(EMPTY_OBJECT_PATHS.contains(path))return json.createObjectNode();
                throw invalid("教务回执缺少数据，请稍后重试");
            }
            if(!business.isTextual())throw invalid("教务响应格式已变化，请反馈管理员");
            byte[] decoded=Base64.getDecoder().decode(business.asText());
            if(decoded.length>1048576)throw unavailable();
            var result=json.readTree(decoded);
            if(result==null||result.isNull()){
                if(EMPTY_ARRAY_PATHS.contains(path))return json.createArrayNode();
                if(EMPTY_OBJECT_PATHS.contains(path))return json.createObjectNode();
                throw invalid("教务返回空数据，请稍后重试");
            }
            return result;
        } catch(ResponseStatusException failure){throw failure;}
        catch(InterruptedException failure){Thread.currentThread().interrupt();throw unavailable();}
        catch(Exception failure){throw unavailable();}
    }
    static ResponseStatusException invalid(String reason){return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,reason);}
    static ResponseStatusException unavailable(){return new ResponseStatusException(HttpStatus.BAD_GATEWAY,"教务暂时无法连接，已保存课表不变，请稍后重试");}
}
