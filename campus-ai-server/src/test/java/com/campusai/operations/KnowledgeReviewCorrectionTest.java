package com.campusai.operations;

import com.campusai.knowledge.entity.KnowledgeDocument;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

@Timeout(20)
class KnowledgeReviewCorrectionTest {
    JdbcTemplate jdbc; DataSourceTransactionManager manager;
    @TempDir Path files;
    final ObjectMapper json = new ObjectMapper();
    final LocalDateTime reviewed = LocalDateTime.of(2026, 11, 13, 0, 0);
    final String provenance = "官网公开缓存核读；原站返回403，未取得原站当前字节。合成证据证明旧日期仅为本站复核期限，原文未列业务终止日。";
    final Map<Long,String> urls = Map.of(135L,"https://tsg.tsguas.edu.cn/info/5817/8373.htm",89L,"https://hqjj.tsguas.edu.cn/lxwm.htm",132L,"https://aqbw.tsguas.edu.cn/",
            27L,"https://xsgz.tsguas.edu.cn/info/1013/2629.htm",43L,"https://tsg.tsguas.edu.cn/info/5829/8398.htm",
            9L,"https://tsg.tsguas.edu.cn/info/4253/2205.htm",14L,"https://tsg.tsguas.edu.cn/info/5756/7893.htm");
    final Map<Long,String> imageUrls = Map.of(
            9L,"https://tsg.tsguas.edu.cn/__local/C/C9/35/E7C7470F4C3F46DCFF0B9AE147E_F1368D55_496B16.jpg",
            14L,"https://tsg.tsguas.edu.cn/__local/D/54/5C/F3700A5AAD50435B4EEBA41B3B5_6CD905DE_3D2FD.jpg");
    final Map<Long,String> imageHashes = Map.of(
            9L,"c5737e5f8385beec16ff1d6caa78437142a00c89c4e6173404edf4468c108dbc",
            14L,"c6c4fbd6eaa2649a56170a8e66820238110a7c5b68e86819842cfa8efff0e95d");
    final Map<Long,String> imageNotes = Map.of(
            9L,"官网公开原图正常GET 200，完整字节与已归档原件一致。已核读借阅规则：教职工额度仅适用于在校教职员工，外聘教师及外来进修人员仅限馆内阅览；未核实个人借阅资格和欠费，临时通知优先。",
            14L,"官网公开原图正常GET 200，完整字节与已归档原件一致。已核读当前官网展示的分区开放时间；保留2025-03-18官方发布日期，未核实现场是否开放及临时停开，不能承诺全年开放。");
    final Map<Long,String> pdfUrls = Map.of(27L,"https://xsgz.tsguas.edu.cn/__local/5/5B/29/FFA266AA8175242C2F0B0E5FE8A_253DA1B3_431056.pdf",
            43L,"https://tsg.tsguas.edu.cn/__local/7/49/29/8A9E0201B410031839BF8DCA354_70E6A2E6_977C5.pdf");
    final Map<Long,String> pdfHashes = Map.of(27L,"99aaa65f59271333c5b4ba3dc44934539df0b8928be8543e34cc56db0ab7350c",
            43L,"efa306d3c21c3ae499e3278d65d61045796056a9df2e86317c075a0eee249299");
    final Map<Long,String> pdfNotes = Map.of(27L,"官网公开原PDF正常GET 200，完整字节与已归档原件一致。资料为2025年9月制度汇编；保留各章节原年份和适用边界，不保证2026全部制度、年度金额或办理日历没有后续修订。",
            43L,"官网公开原PDF正常GET 200，完整字节与已归档原件一致。已核读2026-04-13座位预约流程；未登录预约平台或核实实时余座，后续临时通知优先。");

    @BeforeEach void setup() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:knowledge_maintenance_" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000", "sa", "");
        jdbc = new JdbcTemplate(ds); manager = new DataSourceTransactionManager(ds);
        jdbc.execute("CREATE TABLE schools(id BIGINT PRIMARY KEY,name VARCHAR(120),status INT)");
        jdbc.update("INSERT INTO schools VALUES(1,'天津中德应用技术大学',1)");
        jdbc.execute("CREATE TABLE knowledge_documents(id BIGINT PRIMARY KEY,school_id BIGINT,title VARCHAR(120),category VARCHAR(100),source_department VARCHAR(120),source_url VARCHAR(300),published_at TIMESTAMP,effective_at TIMESTAMP,expires_at TIMESTAMP,reviewed_at TIMESTAMP,review_after TIMESTAMP,review_note VARCHAR(1000),status VARCHAR(20),content_hash CHAR(64),raw_content VARCHAR(20000),created_at TIMESTAMP,updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE knowledge_document_versions(document_id BIGINT PRIMARY KEY,version_number INT,supersedes_document_id BIGINT)");
        jdbc.execute("CREATE TABLE knowledge_chunks(id BIGINT PRIMARY KEY,document_id BIGINT,content VARCHAR(20000))");
        jdbc.execute("CREATE TABLE background_jobs(id BIGINT AUTO_INCREMENT PRIMARY KEY,school_id BIGINT,job_type VARCHAR(40),ref_id BIGINT,dedupe_key VARCHAR(180) UNIQUE,status VARCHAR(20) DEFAULT 'PENDING',attempt_count INT DEFAULT 0,available_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,last_error VARCHAR(1000))");
        jdbc.execute(Files.readString(Path.of("../deploy/migrations/2026-11-13-knowledge-maintenance-audit.sql")));
        for (long id : List.of(9L,14L,27L,43L,89L,132L,135L)) {
            String body="合成公开服务资料"+id+"。原文和所有片段必须保持。"+(id==27?"学籍、学位、资助、申诉与宿舍多主题；不得以短摘要替换。".repeat(400):"");
            jdbc.update("INSERT INTO knowledge_documents(id,school_id,title,category,source_department,source_url,published_at,effective_at,expires_at,status,content_hash,raw_content,created_at) VALUES(?,1,?,?,?,?,?,?,?,'PUBLISHED',?,?,?)",id,"合成服务"+id,"校园服务","合成部门",urls.get(id),LocalDateTime.of(2023,1,1,0,0),null,expiry(id),sha(body),body,LocalDateTime.of(2026,10,4,0,0));
            jdbc.update("INSERT INTO knowledge_document_versions VALUES(?,1,NULL)",id);
            jdbc.update("INSERT INTO knowledge_chunks VALUES(?,?,?)",id,id,body);
        }
    }
    @AfterEach void close() { jdbc.execute("SHUTDOWN"); }
    LocalDateTime expiry(long id) { return LocalDateTime.of(2026,11,id==135||imageUrls.containsKey(id)?9:pdfUrls.containsKey(id)?10:5,0,0); }
    String sha(String text) { return KnowledgeReviewCorrection.sha(text.getBytes(StandardCharsets.UTF_8)); }
    KnowledgeDocument read(long id) {
        var d=jdbc.queryForObject("SELECT * FROM knowledge_documents WHERE id=?",new BeanPropertyRowMapper<>(KnowledgeDocument.class),id);
        d.setVersionNumber(1);d.setHasSuccessor(false);return d;
    }
    KnowledgeReviewCorrection.Entry entry(long id) {
        var d=read(id);
        if (imageUrls.containsKey(id)) return new KnowledgeReviewCorrection.Entry(id,urls.get(id),d.getRevisionTag(),d.getRawContent(),d.getContentHash(),
                expiry(id),reviewed,reviewed.plusDays(7),imageNotes.get(id)+"合成事务验证，旧期限仅为本站复核安排。",
                imageHashes.get(id),"ORIGIN_IMAGE_200",imageUrls.get(id));
        return new KnowledgeReviewCorrection.Entry(id,urls.get(id),d.getRevisionTag(),d.getRawContent(),d.getContentHash(),
                expiry(id),reviewed,reviewed.plusDays(7),pdfNotes.containsKey(id)?pdfNotes.get(id)+"合成事务验证，旧期限仅为本站复核安排。":provenance,
                pdfHashes.getOrDefault(id,"a".repeat(64)),pdfUrls.containsKey(id)?"ORIGIN_PDF_200":"OFFICIAL_CACHE_ORIGIN_403",pdfUrls.get(id));
    }
    KnowledgeReviewCorrection.Plan plan(String operation,Long... ids) {
        return new KnowledgeReviewCorrection.Plan(operation,"deployment-ssh","用户授权纠正已证实的知识复核日期误用",sha(operation),
                Arrays.stream(ids).map(this::entry).toList());
    }
    Map<String,Object> run(KnowledgeReviewCorrection.Plan plan,boolean apply) {
        var tx=new TransactionTemplate(manager);tx.setReadOnly(!apply);tx.setTimeout(10);
        return tx.execute(status->KnowledgeReviewCorrection.execute(plan,jdbc,apply));
    }
    int count(String table){return jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class);}
    List<Map<String,Object>> bodySnapshot(){return jdbc.queryForList("SELECT id,title,category,source_department,source_url,published_at,effective_at,status,content_hash,raw_content,created_at FROM knowledge_documents ORDER BY id");}

    @Test void checkIsReadOnlyAndApplyPreservesFullTextMetadataChunksAndHumanAuditBoundary() throws Exception {
        var plan=plan("fix-three-synthetic",89L,132L,135L);var before=bodySnapshot();var chunks=jdbc.queryForList("SELECT * FROM knowledge_chunks ORDER BY id");
        var check=run(plan,false);assertThat(check.get("mode")).isEqualTo("CHECKED_READ_ONLY");
        assertThat(count("knowledge_maintenance_events")).isZero();assertThat(count("background_jobs")).isZero();
        assertThat(read(135).getExpiresAt()).isEqualTo(expiry(135));
        var result=run(plan,true);assertThat(result.get("mode")).isEqualTo("APPLIED");
        assertThat(bodySnapshot()).isEqualTo(before);assertThat(jdbc.queryForList("SELECT * FROM knowledge_chunks ORDER BY id")).isEqualTo(chunks);
        assertThat(count("knowledge_maintenance_events")).isEqualTo(1);assertThat(count("background_jobs")).isEqualTo(3);
        assertThat(read(135).getExpiresAt()).isNull();assertThat(read(135).getReviewNote()).isEqualTo(provenance);
        var output=json.writeValueAsString(result);assertThat(output).doesNotContain("合成公开服务资料","raw_content","actor_id");
        assertThat(output).contains("SSH_OPERATOR","未取得原站当前字节","\"humanAccountUsed\":false");
        // No users or human audit table exists in this database; a hidden lookup/write would fail.
    }

    @Test void retryReturnsOriginalAuditWithoutRepeatedWritesAndRejectsChangedManifestOrAfterState() throws Exception {
        var plan=plan("idempotent-correction",135L);var first=run(plan,true);var retry=run(plan,true);
        assertThat(retry.get("mode")).isEqualTo("ALREADY_APPLIED");assertThat(json.writeValueAsString(retry.get("before"))).isEqualTo(json.writeValueAsString(first.get("before")));
        assertThat(count("knowledge_maintenance_events")).isEqualTo(1);assertThat(count("background_jobs")).isEqualTo(1);
        var different=new KnowledgeReviewCorrection.Plan(plan.operationId(),plan.operatorRef(),plan.authorizationRef(),"b".repeat(64),plan.documents());
        assertThatThrownBy(()->run(different,true)).hasMessageContaining("another manifest");
        jdbc.update("UPDATE knowledge_documents SET title='另一次已授权修改' WHERE id=135");
        assertThatThrownBy(()->run(plan,true)).hasMessageContaining("Previously applied records have changed");
    }

    @Test void staleRevisionRejectsEvenWhenBodyStillMatchesAndWholeBatchRemainsUntouched() {
        var plan=plan("stale-metadata-case",89L,132L,135L);
        jdbc.update("UPDATE knowledge_documents SET source_department='另一个部门' WHERE id=135");
        assertThatThrownBy(()->run(plan,true)).hasMessageContaining("Document changed since review");
        for(long id:List.of(89L,132L,135L))assertThat(read(id).getExpiresAt()).isEqualTo(expiry(id));
        assertThat(count("knowledge_maintenance_events")).isZero();assertThat(count("background_jobs")).isZero();
    }

    @Test void changedBodyWrongSchoolArchivedSuccessorAndActualExpiryAreRejected() {
        for(String mutation:List.of("school_id=2","status='ARCHIVED'","raw_content='新正文'","source_url='https://other.example/'","expires_at='2027-01-01 00:00:00'")) {
            var p=plan("invalid-"+sha(mutation).substring(0,12),135L);
            var tx=new TransactionTemplate(manager);
            tx.execute(status->{jdbc.update("UPDATE knowledge_documents SET "+mutation+" WHERE id=135");
                assertThatThrownBy(()->KnowledgeReviewCorrection.execute(p,jdbc,true)).isInstanceOf(IllegalStateException.class);
                status.setRollbackOnly();return null;});
        }
        var p=plan("successor-case",135L);jdbc.update("INSERT INTO knowledge_document_versions VALUES(999,2,135)");
        assertThatThrownBy(()->run(p,true)).hasMessageContaining("Document changed since review");
        assertThat(count("knowledge_maintenance_events")).isZero();
    }

    @Test void queueFailureAndAuditFailureRollBackAllMetadata() {
        jdbc.execute("ALTER TABLE background_jobs ADD CONSTRAINT reject_second CHECK (ref_id<>132)");
        assertThatThrownBy(()->run(plan("queue-fails-second",89L,132L,135L),true)).isInstanceOf(RuntimeException.class);
        assertThat(read(89).getExpiresAt()).isEqualTo(expiry(89));assertThat(count("background_jobs")).isZero();
        jdbc.execute("ALTER TABLE background_jobs DROP CONSTRAINT reject_second");
        jdbc.execute("ALTER TABLE knowledge_maintenance_events ADD CONSTRAINT reject_audit CHECK (school_id<>1)");
        assertThatThrownBy(()->run(plan("audit-fails-final",89L,132L,135L),true)).isInstanceOf(RuntimeException.class);
        for(long id:List.of(89L,132L,135L))assertThat(read(id).getExpiresAt()).isEqualTo(expiry(id));
        assertThat(count("knowledge_maintenance_events")).isZero();assertThat(count("background_jobs")).isZero();
    }

    @Test void concurrentSameOperationAppliesOnceAndOtherOperationCannotOverwrite() throws Exception {
        var plan=plan("concurrent-same-plan",89L,135L);var start=new CountDownLatch(1);
        var pool=Executors.newFixedThreadPool(2);
        try {
            Callable<String> call=()->{start.await();return run(plan,true).get("mode").toString();};
            var one=pool.submit(call);var two=pool.submit(call);start.countDown();
            assertThat(List.of(one.get(10,TimeUnit.SECONDS),two.get(10,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("APPLIED","ALREADY_APPLIED");
            assertThat(count("knowledge_maintenance_events")).isEqualTo(1);assertThat(count("background_jobs")).isEqualTo(2);
            var different=new KnowledgeReviewCorrection.Plan("other-operation",plan.operatorRef(),plan.authorizationRef(),sha("other"),plan.documents());
            assertThatThrownBy(()->run(different,true)).hasMessageContaining("Document changed since review");
        } finally {pool.shutdownNow();}
    }

    @Test void manifestRejectsUnknownFieldsUnapprovedDocumentsChangedEvidenceAndFalseOriginClaim() throws Exception {
        Path evidence=files.resolve("evidence.json");Files.writeString(evidence,"合成公开缓存核读证据");
        var row=new LinkedHashMap<String,Object>();var e=entry(135);
        row.put("documentId",135);row.put("sourceUrl",e.sourceUrl());row.put("expectedRevisionTag",e.expectedRevisionTag());
        row.put("content",e.content());row.put("contentSha256",e.contentSha256());row.put("expectedExpiresAt",e.expectedExpiresAt().toString());row.put("expiresAt",null);
        row.put("reviewedAt",reviewed.toString());row.put("reviewAfter",reviewed.plusDays(7).toString());row.put("reviewNote","合成证据证明旧日期为内部复核日，公开原文没有业务终止日。");
        row.put("evidenceKind","OFFICIAL_CACHE_ORIGIN_403");row.put("originHttpStatus",403);row.put("originBytesVerified",false);
        row.put("evidenceFile","evidence.json");row.put("evidenceSha256",KnowledgeReviewCorrection.sha(Files.readAllBytes(evidence)));
        var root=new LinkedHashMap<String,Object>();root.put("version",1);root.put("schoolId",1);root.put("operationId","parser-synthetic");root.put("operatorRef","deployment-ssh");root.put("authorizationRef","explicit owner request");root.put("documents",List.of(row));
        assertThat(KnowledgeReviewCorrection.readPlan(json.valueToTree(root),sha("manifest"),files,true).documents()).hasSize(1);
        row.put("expectedRevisionTag",null);
        assertThat(KnowledgeReviewCorrection.readPlan(json.valueToTree(root),sha("manifest"),files,false).documents()).hasSize(1);
        assertThatThrownBy(()->KnowledgeReviewCorrection.readPlan(json.valueToTree(root),sha("manifest"),files,true)).isInstanceOf(IllegalArgumentException.class);
        row.put("expectedRevisionTag",e.expectedRevisionTag());row.put("publishedAt","2026-01-01");
        assertThatThrownBy(()->KnowledgeReviewCorrection.readPlan(json.valueToTree(root),sha("manifest"),files,true)).hasMessageContaining("Unsupported");
        row.remove("publishedAt");row.put("documentId",70);
        assertThatThrownBy(()->KnowledgeReviewCorrection.readPlan(json.valueToTree(root),sha("manifest"),files,true)).hasMessageContaining("Unapproved");
        row.put("documentId",135);row.put("originBytesVerified",true);
        assertThatThrownBy(()->KnowledgeReviewCorrection.readPlan(json.valueToTree(root),sha("manifest"),files,true)).hasMessageContaining("evidenced");
        row.put("originBytesVerified",false);Files.writeString(evidence,"文件已变化");
        assertThatThrownBy(()->KnowledgeReviewCorrection.readPlan(json.valueToTree(root),sha("manifest"),files,true)).hasMessageContaining("Evidence");
        Files.write(evidence,new byte[1_000_001]);row.put("evidenceSha256",KnowledgeReviewCorrection.sha(Files.readAllBytes(evidence)));
        assertThatThrownBy(()->KnowledgeReviewCorrection.readPlan(json.valueToTree(root),sha("manifest"),files,true)).hasMessageContaining("Evidence");
    }

    @Test void originPdfPairPreservesEveryTopicAndReplaysWithoutChangingLegacyCorrections() throws Exception {
        var legacy=plan("legacy-before-pdfs",135L);var oldReceipt=run(legacy,true);
        var p=plan("origin-pdf-pair",27L,43L);var bodies=bodySnapshot();
        var chunks=jdbc.queryForList("SELECT * FROM knowledge_chunks ORDER BY id");
        var versions=jdbc.queryForList("SELECT * FROM knowledge_document_versions ORDER BY document_id");
        assertThat(read(27).getRawContent().length()).isGreaterThan(9383);
        assertThat(run(p,false).get("mode")).isEqualTo("CHECKED_READ_ONLY");
        var first=run(p,true);assertThat(run(p,true).get("mode")).isEqualTo("ALREADY_APPLIED");
        assertThat(bodySnapshot()).isEqualTo(bodies);
        assertThat(jdbc.queryForList("SELECT * FROM knowledge_chunks ORDER BY id")).isEqualTo(chunks);
        assertThat(jdbc.queryForList("SELECT * FROM knowledge_document_versions ORDER BY document_id")).isEqualTo(versions);
        assertThat(read(27).getReviewNote()).contains("2025年9月", "不保证2026全部制度");
        assertThat(read(43).getReviewNote()).contains("未登录预约平台");
        assertThat(read(27).getExpiresAt()).isNull();assertThat(read(43).getExpiresAt()).isNull();
        assertThat(json.writeValueAsString(first.get("evidence"))).contains("ORIGIN_PDF_200", "originBytesVerified\":true",pdfHashes.get(27L));
        assertThat(json.writeValueAsString(run(legacy,true).get("evidence"))).isEqualTo(json.writeValueAsString(oldReceipt.get("evidence")));
        assertThat(count("knowledge_maintenance_events")).isEqualTo(2);assertThat(count("background_jobs")).isEqualTo(3);
    }

    @Test void originImagesPreserveBodyOfficialDatesChunksAndLegacyReceiptOnReplay() throws Exception {
        var old=plan("old-pdf-before-image",27L,43L);var oldReceipt=run(old,true);
        var p=plan("image-pair-correction",9L,14L);var body=bodySnapshot();
        var chunks=jdbc.queryForList("SELECT * FROM knowledge_chunks ORDER BY id");
        assertThat(run(p,false).get("mode")).isEqualTo("CHECKED_READ_ONLY");
        var applied=run(p,true);assertThat(run(p,true).get("mode")).isEqualTo("ALREADY_APPLIED");
        assertThat(bodySnapshot()).isEqualTo(body);
        assertThat(jdbc.queryForList("SELECT * FROM knowledge_chunks ORDER BY id")).isEqualTo(chunks);
        assertThat(read(9).getExpiresAt()).isNull();assertThat(read(14).getExpiresAt()).isNull();
        assertThat(read(9).getReviewNote()).contains("在校教职员工","外聘教师");
        assertThat(read(14).getReviewNote()).contains("2025-03-18","不能承诺全年开放");
        assertThat(json.writeValueAsString(applied.get("evidence"))).contains("ORIGIN_IMAGE_200","originImageUrl","originBytesVerified\":true").doesNotContain("originPdfUrl");
        assertThat(json.writeValueAsString(run(old,true).get("evidence"))).isEqualTo(json.writeValueAsString(oldReceipt.get("evidence")));
        assertThat(count("knowledge_maintenance_events")).isEqualTo(2);assertThat(count("background_jobs")).isEqualTo(4);
    }

    @Test void imagePairRejectsStaleSecondDocumentBeforeAnyWriteAndRollsBackAuditFailure() {
        var p=plan("image-stale-second",9L,14L);jdbc.update("UPDATE knowledge_documents SET title='更新后的标题' WHERE id=14");
        assertThatThrownBy(()->run(p,true)).hasMessageContaining("Document changed since review");
        assertThat(read(9).getExpiresAt()).isEqualTo(expiry(9));assertThat(count("background_jobs")).isZero();
        var fresh=plan("image-audit-failure",9L,14L);
        jdbc.execute("ALTER TABLE knowledge_maintenance_events ADD CONSTRAINT reject_image_audit CHECK(school_id<>1)");
        assertThatThrownBy(()->run(fresh,true)).isInstanceOf(RuntimeException.class);
        assertThat(read(9).getExpiresAt()).isEqualTo(expiry(9));assertThat(read(14).getExpiresAt()).isEqualTo(expiry(14));
        assertThat(count("knowledge_maintenance_events")).isZero();assertThat(count("background_jobs")).isZero();
    }

    @Test void imageVerifierRejectsSubstitutionIncompleteBytesFalseOriginAndSymlinks() throws Exception {
        byte[] bytes={(byte)0xff,(byte)0xd8,1,2,3,(byte)0xff,(byte)0xd9};
        Path image=files.resolve("synthetic.jpg");Files.write(image,bytes);String hash=KnowledgeReviewCorrection.sha(bytes);
        var approved=new KnowledgeReviewCorrection.OriginImage("https://school.example/synthetic.jpg",hash,"synthetic");
        var row=new LinkedHashMap<String,Object>();row.put("originHttpStatus",200);row.put("originBytesVerified",true);
        row.put("originImageUrl",approved.url());row.put("evidenceFile","synthetic.jpg");
        KnowledgeReviewCorrection.verifyOriginImage(json.valueToTree(row),files,hash,approved);
        row.put("originPdfUrl",approved.url());
        assertThatThrownBy(()->KnowledgeReviewCorrection.verifyOriginImage(json.valueToTree(row),files,hash,approved)).hasMessageContaining("origin claim");
        row.remove("originPdfUrl");row.put("originBytesVerified",false);
        assertThatThrownBy(()->KnowledgeReviewCorrection.verifyOriginImage(json.valueToTree(row),files,hash,approved)).hasMessageContaining("origin claim");
        row.put("originBytesVerified",true);row.put("originImageUrl","https://wrong.example/image.jpg");
        assertThatThrownBy(()->KnowledgeReviewCorrection.verifyOriginImage(json.valueToTree(row),files,hash,approved)).hasMessageContaining("source");
        row.put("originImageUrl",approved.url());Files.writeString(image,"not an image");
        String invalid=sha("not an image");var invalidApproved=new KnowledgeReviewCorrection.OriginImage(approved.url(),invalid,"synthetic");
        assertThatThrownBy(()->KnowledgeReviewCorrection.verifyOriginImage(json.valueToTree(row),files,invalid,invalidApproved)).hasMessageContaining("complete JPEG");
        assertThatThrownBy(()->KnowledgeReviewCorrection.verifyOriginImage(json.valueToTree(row),files,hash,approved)).hasMessageContaining("Evidence");
        Files.write(image,bytes);Files.createSymbolicLink(files.resolve("linked.jpg"),image);row.put("evidenceFile","linked.jpg");
        assertThatThrownBy(()->KnowledgeReviewCorrection.verifyOriginImage(json.valueToTree(row),files,hash,approved)).hasMessageContaining("location");
        row.put("evidenceFile","synthetic.jpg");Files.write(image,new byte[6*1024*1024+1]);
        assertThatThrownBy(()->KnowledgeReviewCorrection.verifyOriginImage(json.valueToTree(row),files,hash,approved)).hasMessageContaining("Evidence");
    }

    @Test void originPdfPairRejectsChangedTagBodySourceExpiryAndSuccessorAtomically() {
        for(String mutation:List.of("source_department='新部门'","raw_content='短模板'","content_hash='"+"b".repeat(64)+"'",
                "source_url='https://school.example/not-reviewed'","expires_at='2027-01-01 00:00:00'","status='ARCHIVED'")) {
            var p=plan("pdf-conflict-"+sha(mutation).substring(0,12),27L,43L);
            var tx=new TransactionTemplate(manager);
            tx.execute(status->{jdbc.update("UPDATE knowledge_documents SET "+mutation+" WHERE id=43");
                assertThatThrownBy(()->KnowledgeReviewCorrection.execute(p,jdbc,true)).isInstanceOf(IllegalStateException.class);
                assertThat(read(27).getExpiresAt()).isEqualTo(expiry(27));status.setRollbackOnly();return null;});
        }
        var p=plan("pdf-successor-case",27L,43L);
        jdbc.update("INSERT INTO knowledge_document_versions VALUES(999,2,43)");
        assertThatThrownBy(()->run(p,true)).hasMessageContaining("Document changed since review");
        assertThat(count("knowledge_maintenance_events")).isZero();assertThat(count("background_jobs")).isZero();
        assertThatThrownBy(()->run(plan("pdf-batch-too-large",27L,43L,89L,135L),true)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void originPdfQueueAndAuditFailureRollBackTheWholePair() {
        var before=bodySnapshot();jdbc.execute("ALTER TABLE background_jobs ADD CONSTRAINT reject_pdf_second CHECK(ref_id<>43)");
        assertThatThrownBy(()->run(plan("pdf-queue-failure",27L,43L),true)).isInstanceOf(RuntimeException.class);
        jdbc.execute("ALTER TABLE background_jobs DROP CONSTRAINT reject_pdf_second");
        jdbc.execute("ALTER TABLE knowledge_maintenance_events ADD CONSTRAINT reject_pdf_audit CHECK(school_id<>1)");
        assertThatThrownBy(()->run(plan("pdf-audit-failure",27L,43L),true)).isInstanceOf(RuntimeException.class);
        assertThat(bodySnapshot()).isEqualTo(before);
        for(long id:List.of(27L,43L))assertThat(read(id).getExpiresAt()).isEqualTo(expiry(id));
        assertThat(count("knowledge_maintenance_events")).isZero();assertThat(count("background_jobs")).isZero();
    }

    @Test void originPdfConcurrentRetryCommitsOnce() throws Exception {
        var p=plan("pdf-concurrent-retry",27L,43L);var start=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try {
            Callable<String> call=()->{start.await();return run(p,true).get("mode").toString();};
            var a=pool.submit(call);var b=pool.submit(call);start.countDown();
            assertThat(List.of(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder("APPLIED","ALREADY_APPLIED");
            assertThat(count("knowledge_maintenance_events")).isEqualTo(1);assertThat(count("background_jobs")).isEqualTo(2);
        } finally {pool.shutdownNow();}
    }

    @Test void portablePdfEvidenceChecksBytesSizeOriginAndPathsWithoutArchivedResearchFiles() throws Exception {
        // Synthetic policy injection tests only the byte verifier; production readPlan always uses its fixed map.
        byte[] bytes=new byte[1_100_000];Arrays.fill(bytes,(byte)'x');System.arraycopy("%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII),0,bytes,0,9);
        Path pdf=files.resolve("synthetic.pdf");Files.write(pdf,bytes);String hash=KnowledgeReviewCorrection.sha(bytes);
        var approved=new KnowledgeReviewCorrection.OriginPdf("https://school.example/synthetic.pdf",hash,"synthetic");
        var row=new LinkedHashMap<String,Object>();row.put("originHttpStatus",200);row.put("originBytesVerified",true);
        row.put("originPdfUrl",approved.url());row.put("evidenceFile","synthetic.pdf");
        KnowledgeReviewCorrection.verifyOriginPdf(json.valueToTree(row),files,hash,approved);
        row.put("originHttpStatus",403);
        assertThatThrownBy(()->KnowledgeReviewCorrection.verifyOriginPdf(json.valueToTree(row),files,hash,approved)).hasMessageContaining("origin claim");
        row.put("originHttpStatus",200);row.put("originBytesVerified",false);
        assertThatThrownBy(()->KnowledgeReviewCorrection.verifyOriginPdf(json.valueToTree(row),files,hash,approved)).hasMessageContaining("origin claim");
        row.put("originBytesVerified",true);row.put("originPdfUrl","https://other.example/changed.pdf");
        assertThatThrownBy(()->KnowledgeReviewCorrection.verifyOriginPdf(json.valueToTree(row),files,hash,approved)).hasMessageContaining("source");
        row.put("originPdfUrl",approved.url());Files.writeString(pdf,"changed");
        assertThatThrownBy(()->KnowledgeReviewCorrection.verifyOriginPdf(json.valueToTree(row),files,hash,approved)).hasMessageContaining("Evidence");
        String html="<html>not a pdf</html>";Files.writeString(pdf,html);String htmlHash=sha(html);
        var htmlApproved=new KnowledgeReviewCorrection.OriginPdf(approved.url(),htmlHash,"synthetic");
        assertThatThrownBy(()->KnowledgeReviewCorrection.verifyOriginPdf(json.valueToTree(row),files,htmlHash,htmlApproved)).hasMessageContaining("not a PDF");
        Files.write(pdf,new byte[6*1024*1024+1]);
        assertThatThrownBy(()->KnowledgeReviewCorrection.verifyOriginPdf(json.valueToTree(row),files,hash,approved)).hasMessageContaining("Evidence");
        Files.write(pdf,bytes);Path link=files.resolve("link.pdf");Files.createSymbolicLink(link,pdf);row.put("evidenceFile","link.pdf");
        assertThatThrownBy(()->KnowledgeReviewCorrection.verifyOriginPdf(json.valueToTree(row),files,hash,approved)).hasMessageContaining("location");
        row.put("evidenceFile",pdf.toAbsolutePath().toString());
        Files.createDirectory(files.resolve("isolated"));
        assertThatThrownBy(()->KnowledgeReviewCorrection.verifyOriginPdf(json.valueToTree(row),files.resolve("isolated"),hash,approved)).hasMessageContaining("location");
    }

    @Test void pdfManifestCannotSubstituteSyntheticPdfOrUseCacheEvidenceForNewDocuments() throws Exception {
        Files.writeString(files.resolve("fake.pdf"),"%PDF-1.7\nSynthetic public fixture only");
        var e=entry(27);var row=new LinkedHashMap<String,Object>();
        row.put("documentId",27);row.put("sourceUrl",e.sourceUrl());row.put("expectedRevisionTag",e.expectedRevisionTag());
        row.put("content",e.content());row.put("contentSha256",e.contentSha256());row.put("expectedExpiresAt",e.expectedExpiresAt().toString());row.put("expiresAt",null);
        row.put("reviewedAt",reviewed.toString());row.put("reviewAfter",reviewed.plusDays(7).toString());row.put("reviewNote","旧日期仅为内部复核期限。");
        row.put("evidenceKind","ORIGIN_PDF_200");row.put("originHttpStatus",200);row.put("originBytesVerified",true);
        row.put("originPdfUrl",pdfUrls.get(27L));row.put("evidenceFile","fake.pdf");row.put("evidenceSha256",KnowledgeReviewCorrection.sha(Files.readAllBytes(files.resolve("fake.pdf"))));
        var root=Map.of("version",1,"schoolId",1,"operationId","pdf-manifest-case","operatorRef","deployment-ssh","authorizationRef","explicit owner request","documents",List.of(row));
        assertThatThrownBy(()->KnowledgeReviewCorrection.readPlan(json.valueToTree(root),sha("pdf-manifest"),files,true)).hasMessageContaining("fingerprint");
        row.put("evidenceSha256",pdfHashes.get(27L));
        assertThatThrownBy(()->KnowledgeReviewCorrection.readPlan(json.valueToTree(root),sha("pdf-manifest"),files,true)).hasMessageContaining("Evidence");
        row.put("evidenceKind","OFFICIAL_CACHE_ORIGIN_403");row.put("originHttpStatus",403);row.put("originBytesVerified",false);row.remove("originPdfUrl");
        assertThatThrownBy(()->KnowledgeReviewCorrection.readPlan(json.valueToTree(root),sha("pdf-manifest"),files,true)).hasMessageContaining("Unapproved evidence");
        row.put("evidenceKind","ORIGIN_PDF_200");row.put("documentId",135);
        assertThatThrownBy(()->KnowledgeReviewCorrection.readPlan(json.valueToTree(root),sha("pdf-manifest"),files,true)).hasMessageContaining("Unapproved origin");
    }

    @Test void publicServiceTimeoutEvidenceRequiresApprovedSourceAndExactReviewedBody() throws Exception {
        checkPublicServiceEvidence(36L, "https://zhda.tsguas.edu.cn/fwly/fwly.htm", "2026-11-10T00:00");
        checkPublicServiceEvidence(59L, "https://zs.tsguas.edu.cn/", "2026-11-10T00:00");
        checkPublicServiceEvidence(68L, "https://zs.tsguas.edu.cn/info/1006/1847.htm", "2026-11-11T00:00");
        checkPublicServiceEvidence(120L, "https://jwc.tsguas.edu.cn/bu_men_jian_j.htm", "2026-11-13T00:00");
        checkPublicServiceEvidence(137L, "https://tsg.tsguas.edu.cn/gzxx.htm", "2026-11-13T00:00");
        checkPublicServiceEvidence(170L, "https://cwsj.tsguas.edu.cn/bmjj/lxwm.htm", "2026-11-10T00:00");
    }

    @Test void employmentPageRequiresPinnedOriginHtmlBytes() throws Exception {
        var row = json.createObjectNode();
        row.put("documentId", 86).putNull("expiresAt").put("evidenceKind", "ORIGIN_HTML_200")
                .put("originHttpStatus", 200).put("originBytesVerified", true).put("evidenceFile", "employment.html");
        String otherHtml = "<!doctype html><title>Different page</title>";
        Files.writeString(files.resolve("employment.html"), otherHtml);
        var manifest = json.createObjectNode().put("version", 1).put("schoolId", 1);
        manifest.putArray("documents").add(row);
        row.put("evidenceSha256", sha(otherHtml));
        assertThatThrownBy(() -> KnowledgeReviewCorrection.readPlan(manifest, sha("employment"), files, false))
                .hasMessageContaining("Unapproved public service HTML evidence");
        row.put("evidenceSha256", "5e25a0c9ebc44d29f5b522c34316fdfe6966b9faf266d904ed62fb6bf484e0b9");
        assertThatThrownBy(() -> KnowledgeReviewCorrection.readPlan(manifest, sha("employment"), files, false))
                .hasMessageContaining("Evidence file fingerprint");
    }

    private void checkPublicServiceEvidence(long documentId, String source, String expectedExpiry) throws Exception {
        String body = "未经复核的替换内容";
        var evidence = new LinkedHashMap<>(Map.of("sourceUrl", source, "evidenceUrl", source,
                "originResult", "TIMEOUT", "reviewedClaims", "合成证据"));
        var row = new LinkedHashMap<String, Object>();
        row.put("documentId", documentId);
        row.put("sourceUrl", source);
        row.put("content", body);
        row.put("contentSha256", sha(body));
        row.put("expectedExpiresAt", expectedExpiry);
        row.put("expiresAt", null);
        row.put("reviewedAt", reviewed.toString());
        row.put("reviewAfter", reviewed.plusDays(7).toString());
        row.put("reviewNote", "本站复核日期纠正");
        row.put("evidenceKind", "OFFICIAL_CACHE_ORIGIN_TIMEOUT");
        row.put("originBytesVerified", false);
        row.put("evidenceFile", "service.json");
        var plan = Map.of("version", 1, "schoolId", 1, "operationId", "service-review-case",
                "operatorRef", "deployment-ssh", "authorizationRef", "isolated test", "documents", List.of(row));
        String evidenceJson = json.writeValueAsString(evidence);
        Files.writeString(files.resolve("service.json"), evidenceJson);
        row.put("evidenceSha256", sha(evidenceJson));
        assertThatThrownBy(() -> KnowledgeReviewCorrection.readPlan(json.valueToTree(plan), sha("service-plan"), files, false))
                .hasMessageContaining("Unapproved evidence kind");
        row.put("originHttpStatus", 200);
        assertThatThrownBy(() -> KnowledgeReviewCorrection.readPlan(json.valueToTree(plan), sha("service-plan"), files, false))
                .hasMessageContaining("Unverified public service origin claim");
        row.remove("originHttpStatus");
        evidence.put("evidenceUrl", "https://example.invalid/archive");
        evidenceJson = json.writeValueAsString(evidence);
        Files.writeString(files.resolve("service.json"), evidenceJson);
        row.put("evidenceSha256", sha(evidenceJson));
        assertThatThrownBy(() -> KnowledgeReviewCorrection.readPlan(json.valueToTree(plan), sha("service-plan"), files, false))
                .hasMessageContaining("Unapproved public service source evidence");
    }
}
