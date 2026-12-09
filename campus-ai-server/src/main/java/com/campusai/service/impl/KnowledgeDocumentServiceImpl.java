package com.campusai.service.impl;

import com.campusai.dto.CreateKnowledgeDocumentRequest;
import com.campusai.dto.KnowledgeImportResponse;
import com.campusai.knowledge.entity.KnowledgeChunk;
import com.campusai.knowledge.entity.KnowledgeDocument;
import com.campusai.knowledge.model.KnowledgeDocumentVersion;
import com.campusai.knowledge.semantic.KnowledgeIndexRequested;
import com.campusai.mapper.KnowledgeChunkMapper;
import com.campusai.mapper.KnowledgeDocumentMapper;
import com.campusai.mapper.KnowledgeDocumentEventMapper;
import com.campusai.mapper.KnowledgeDocumentVersionMapper;
import com.campusai.service.KnowledgeDocumentService;
import org.springframework.http.HttpStatus;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import static com.campusai.knowledge.KnowledgeFreshness.SOURCE_WITHDRAWN;

@Service
public class KnowledgeDocumentServiceImpl
        implements KnowledgeDocumentService {

    private static final int CHUNK_SIZE = 600;
    private static final int CHUNK_OVERLAP = 100;
    private static final int MIN_CHUNK_BREAK = 260;

    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeChunkMapper chunkMapper;
    private final KnowledgeDocumentEventMapper eventMapper;
    private final KnowledgeDocumentVersionMapper versionMapper;
    private final ApplicationEventPublisher events;

    public KnowledgeDocumentServiceImpl(
            KnowledgeDocumentMapper documentMapper,
            KnowledgeChunkMapper chunkMapper,
            KnowledgeDocumentEventMapper eventMapper,
            KnowledgeDocumentVersionMapper versionMapper,
            ApplicationEventPublisher events) {

        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.eventMapper = eventMapper;
        this.versionMapper = versionMapper;
        this.events = events;
    }

    @Override
    public List<KnowledgeDocument> findRecent(Long schoolId) {
        return documentMapper.findRecentBySchoolId(schoolId);
    }

    @Override
    public List<KnowledgeDocument> scan(Long schoolId, Long beforeId) {
        if (beforeId != null && beforeId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "资料分页位置无效");
        }
        return documentMapper.scanBySchoolId(schoolId, beforeId);
    }

    @Override @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ,timeout=8)
    public DocumentPage editablePage(Long schoolId,int page,int size,String search) {
        String q=search==null?"":search.trim();
        if(schoolId==null || schoolId<1 || page<0 || page>100000 || size<1 || size>100 || q.length()>100)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"资料页码或搜索无效");
        String pattern=q.isEmpty()?null:"%"+q.replace("!","!!").replace("%","!%").replace("_","!_")+"%";
        int total=documentMapper.countEditable(schoolId,pattern),pages=(total+size-1)/size;
        if(page>0&&page>=pages)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"资料页已变化，请回到第一页");
        return new DocumentPage(documentMapper.pageEditable(schoolId,pattern,page*size,size).stream().map(d->new DocumentOption(d.getId(),d.getTitle(),d.getCategory())).toList(),page,size,total,pages,q);
    }

    @Override
    public KnowledgeDocument findOne(Long schoolId, Long documentId) {
        KnowledgeDocument document = documentMapper.findByIdAndSchoolId(documentId, schoolId);
        if (document == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "资料不存在");
        return withVersion(document);
    }

    private KnowledgeDocument withVersion(KnowledgeDocument document) {
        Long documentId = document.getId();
        KnowledgeDocumentVersion version = versionMapper.findByDocumentId(documentId);
        document.setVersionNumber(version == null ? 1 : version.getVersionNumber());
        document.setHasSuccessor(versionMapper.countSuccessors(documentId) > 0);
        return document;
    }

    @Override
    public List<KnowledgeDocument> findVersions(Long schoolId, Long documentId) {
        KnowledgeDocument document = findOne(schoolId, documentId);
        KnowledgeDocumentVersion version = versionMapper.findByDocumentId(documentId);
        if (version == null) return List.of(document);
        return documentMapper.findVersions(schoolId, version.getRootDocumentId());
    }

    @Override
    @Transactional
    public KnowledgeImportResponse revise(Long schoolId, Long documentId, Long actorId,
                                          CreateKnowledgeDocumentRequest request) {
        if (!schoolId.equals(request.getSchoolId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "只能修订本校资料");
        }
        KnowledgeDocument previous;
        if (request.getExpectedRevisionTag() != null) {
            previous = documentMapper.findLockedByIdAndSchoolId(documentId, schoolId);
            if (previous == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "资料不存在");
            previous = withVersion(previous);
        } else previous = findOne(schoolId, documentId);
        if(request.getExpectedRevisionTag()!=null && !request.getExpectedRevisionTag().equals(previous.getRevisionTag()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"资料已在预览后更新，请重新核对正文、日期与来源；未覆盖新版本");
        if (!"PUBLISHED".equals(previous.getStatus())
                || versionMapper.countSuccessors(documentId) != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "只能修订当前发布的最新版本");
        }
        validateDates(request);
        String normalizedContent = normalizeContent(request.getContent());
        String contentHash = calculateSha256(normalizedContent);
        KnowledgeDocument corrected = createDocument(request, normalizedContent, contentHash);
        if (!request.isExpiresAtProvided()) corrected.setExpiresAt(previous.getExpiresAt());
        boolean unchangedSource = Objects.equals(previous.getContentHash(), contentHash)
                && Objects.equals(previous.getTitle(), request.getTitle().trim())
                && Objects.equals(previous.getCategory(), request.getCategory().trim())
                && Objects.equals(previous.getSourceDepartment(), trimToNull(request.getSourceDepartment()))
                && Objects.equals(previous.getSourceUrl(), trimToNull(request.getSourceUrl()));
        if (unchangedSource) {
            if (!request.isReviewedAtProvided()) corrected.setReviewedAt(previous.getReviewedAt());
            if (!request.isReviewAfterProvided()) corrected.setReviewAfter(previous.getReviewAfter());
            if (!request.isReviewNoteProvided()) corrected.setReviewNote(previous.getReviewNote());
        }
        if ((!Objects.equals(previous.getContentHash(), contentHash) || !Objects.equals(previous.getSourceUrl(), corrected.getSourceUrl())) && corrected.getReviewedAt() != null
                && Objects.equals(previous.getReviewedAt(), corrected.getReviewedAt()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "正文已变化或来源不同，请重新核读并更新实际核读时间，或清除旧核读信息");
        validateReview(corrected);
        boolean reviewChanged = !sameReview(previous, corrected);
        boolean clearingExpiry = previous.getExpiresAt() != null && corrected.getExpiresAt() == null;
        // A new body without review fields invalidates its old review; it does not claim a new human review.
        boolean reviewAssertion = request.hasReviewFields() && reviewChanged;
        if (reviewAssertion || clearingExpiry) {
            if (request.getExpectedRevisionTag() == null || trimToNull(request.getReviewNote()) == null)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "复核修改或清除旧失效日期须重新读取版本，并填写核读依据");
        }
        if (unchangedSource) {
            if (Objects.equals(previous.getPublishedAt(), request.getPublishedAt())
                    && Objects.equals(previous.getEffectiveAt(), request.getEffectiveAt())
                    && Objects.equals(previous.getExpiresAt(), corrected.getExpiresAt()) && !reviewChanged) {
                return new KnowledgeImportResponse(documentId, 0, true);
            }
            if (documentMapper.updateDates(previous, corrected) != 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "资料日期已被修改，请重新读取后核对");
            }
            String audit = "日期更正；发布时间 " + previous.getPublishedAt() + " → " + request.getPublishedAt()
                    + "；生效时间 " + previous.getEffectiveAt() + " → " + request.getEffectiveAt()
                    + "；失效时间 " + previous.getExpiresAt() + " → " + corrected.getExpiresAt();
            int auditRows = reviewChanged || clearingExpiry
                    ? eventMapper.insertReview(documentId, actorId, "PUBLISHED", "PUBLISHED", "资料日期与本站复核更正", reviewDetails(previous, corrected))
                    : eventMapper.insert(documentId, actorId, "PUBLISHED", "PUBLISHED", audit);
            if (auditRows != 1) {
                throw new IllegalStateException("资料日期审计保存失败");
            }
            events.publishEvent(new KnowledgeIndexRequested(schoolId, documentId));
            return new KnowledgeImportResponse(documentId, 0, false, true);
        }
        if (documentMapper.updateStatus(documentId, schoolId, "PUBLISHED", "ARCHIVED") != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "资料已被其他管理员修改");
        }
        int archivedAudit = reviewAssertion || clearingExpiry
                ? eventMapper.insertReview(documentId, actorId, "PUBLISHED", "ARCHIVED", "由核读后的新版本替代", reviewDetails(previous, corrected))
                : eventMapper.insert(documentId, actorId, "PUBLISHED", "ARCHIVED", "由新版本替代");
        if (archivedAudit != 1) throw new IllegalStateException("资料修订审计保存失败");
        request.setExpiresAt(corrected.getExpiresAt());
        KnowledgeImportResponse imported = importDocument(request, actorId);
        if (imported.duplicate()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "修订正文与现有资料重复");
        }
        KnowledgeDocumentVersion oldVersion = versionMapper.findByDocumentId(documentId);
        Long rootId = oldVersion == null ? documentId : oldVersion.getRootDocumentId();
        int nextVersion = oldVersion == null ? 2 : oldVersion.getVersionNumber() + 1;
        if (oldVersion == null) {
            KnowledgeDocumentVersion root = new KnowledgeDocumentVersion();
            root.setDocumentId(documentId);
            root.setRootDocumentId(documentId);
            root.setVersionNumber(1);
            versionMapper.insert(root);
        }
        if (versionMapper.updateLink(imported.documentId(), rootId, nextVersion, documentId) != 1) {
            throw new IllegalStateException("资料版本关联失败");
        }
        return imported;
    }

    @Override
    @Transactional
    public List<KnowledgeImportResponse> reviseBatch(Long schoolId, Long actorId,
                                                     List<RevisionInput> revisions) {
        if (revisions == null || revisions.isEmpty() || revisions.size() > 20) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每批须提交1至20份修订");
        }
        for (RevisionInput revision : revisions) {
            if (revision == null || revision.documentId() == null || revision.document() == null
                    || !schoolId.equals(revision.document().getSchoolId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "批量修订只能包含本校有效资料");
            }
        }
        return revisions.stream().map(item -> revise(
                schoolId, item.documentId(), actorId, item.document())).toList();
    }

    @Override
    @Transactional
    public KnowledgeDocument setPublished(Long schoolId, Long documentId, Long actorId,
                                          boolean published, String note) {
        KnowledgeDocument document = documentMapper.findByIdAndSchoolId(documentId, schoolId);
        if (document == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "资料不存在");
        }
        if (SOURCE_WITHDRAWN.equals(document.getStatus()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "官网来源已撤销，请通过官网来源核对恢复引用");
        String next = published ? "PUBLISHED" : "ARCHIVED";
        if (next.equals(document.getStatus())) return document;
        if (published && versionMapper.countSuccessors(documentId) != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "旧版本不能重新发布");
        }
        if (documentMapper.updateStatus(documentId, schoolId, document.getStatus(), next) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "资料状态已被其他管理员修改");
        }
        eventMapper.insert(documentId, actorId, document.getStatus(), next,
                note == null || note.isBlank() ? null : note.trim());
        return findOne(schoolId, documentId);
    }

    @Override
    @Transactional
    public void restoreReviewedSource(Long schoolId, Long documentId, Long actorId) {
        if (versionMapper.countSuccessors(documentId) != 0
                || documentMapper.updateStatus(documentId, schoolId, SOURCE_WITHDRAWN, "PUBLISHED") != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "资料状态已变化，请重新核对官网来源");
        if (eventMapper.insert(documentId, actorId, SOURCE_WITHDRAWN, "PUBLISHED", "已核对官网恢复的正文") != 1)
            throw new IllegalStateException("资料恢复审计保存失败");
        events.publishEvent(new KnowledgeIndexRequested(schoolId, documentId));
    }

    @Override
    @Transactional
    public KnowledgeImportResponse importDocument(
            CreateKnowledgeDocumentRequest request) {
        return importDocument(request, null);
    }

    @Override
    @Transactional
    public KnowledgeImportResponse importDocument(CreateKnowledgeDocumentRequest request, Long actorId) {

        validateDates(request);

        String normalizedContent =
                normalizeContent(request.getContent());

        String contentHash =
                calculateSha256(normalizedContent);

        KnowledgeDocument document = createDocument(request, normalizedContent, contentHash);
        validateReview(document);
        if (request.hasReviewFields() && (document.getReviewedAt() != null || document.getReviewAfter() != null || document.getReviewNote() != null)
                && (actorId == null || trimToNull(request.getReviewNote()) == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "本站复核须由已登录管理员提交核读依据");
        }

        KnowledgeDocument existingDocument =
                documentMapper.findBySchoolIdAndContentHash(
                        request.getSchoolId(),
                        contentHash
                );

        if (existingDocument != null) {
            if (!"PUBLISHED".equals(existingDocument.getStatus())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "相同正文已存在于下架或历史资料 #" + existingDocument.getId()
                                + "，请核对版本并决定是否重新发布");
            }
            if (request.hasReviewFields() && !sameReview(existingDocument, document))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "相同正文已存在，复核信息须读取现有版本后通过资料修订保存");
            return new KnowledgeImportResponse(
                    existingDocument.getId(),
                    0,
                    true
            );
        }

        List<KnowledgeDocument> conflicts = documentMapper.findPotentialConflicts(
                request.getSchoolId(), request.getTitle().trim(), trimToNull(request.getSourceUrl()));
        if (conflicts != null && !conflicts.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "发现同来源或同标题的已发布资料 #" + conflicts.get(0).getId()
                            + "，请核实后修订该资料，不能直接覆盖或并存");
        }

        int documentRows =
                documentMapper.insert(document);

        if (documentRows != 1) {
            throw new IllegalStateException(
                    "知识库资料保存失败"
            );
        }
        if (actorId != null && (document.getReviewedAt() != null || document.getReviewAfter() != null || document.getReviewNote() != null)
                && eventMapper.insertReview(document.getId(), actorId, null, "PUBLISHED", "首次收录本站核读记录", reviewDetails(null, document)) != 1)
            throw new IllegalStateException("资料复核审计保存失败");

        KnowledgeDocumentVersion first = new KnowledgeDocumentVersion();
        first.setDocumentId(document.getId());
        first.setRootDocumentId(document.getId());
        first.setVersionNumber(1);
        versionMapper.insert(first);

        int chunkCount =
                splitAndSaveChunks(
                        document.getId(),
                        document.getTitle(),
                        normalizedContent
                );

        events.publishEvent(new KnowledgeIndexRequested(request.getSchoolId(), document.getId()));

        return new KnowledgeImportResponse(
                document.getId(),
                chunkCount,
                false
        );
    }

    @Override
    @Transactional
    public List<KnowledgeImportResponse> importBatch(Long schoolId,
                                                     List<CreateKnowledgeDocumentRequest> requests) {
        return importBatch(schoolId, null, requests);
    }

    @Override
    @Transactional
    public List<KnowledgeImportResponse> importBatch(Long schoolId, Long actorId,
                                                     List<CreateKnowledgeDocumentRequest> requests) {
        if (requests == null || requests.isEmpty() || requests.size() > 20) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每批须提交1至20份资料");
        }
        for (CreateKnowledgeDocumentRequest request : requests) {
            if (request == null || !schoolId.equals(request.getSchoolId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "批量导入只能包含本校资料");
            }
        }
        return requests.stream().map(request -> importDocument(request, actorId)).toList();
    }

    private void validateDates(CreateKnowledgeDocumentRequest request) {
        if (request.getEffectiveAt() != null && request.getExpiresAt() != null
                && !request.getExpiresAt().isAfter(request.getEffectiveAt())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "资料失效时间必须晚于生效时间");
        }
    }

    private KnowledgeDocument createDocument(
            CreateKnowledgeDocumentRequest request,
            String normalizedContent,
            String contentHash) {

        KnowledgeDocument document =
                new KnowledgeDocument();

        document.setSchoolId(request.getSchoolId());

        document.setTitle(
                request.getTitle().trim()
        );

        document.setCategory(
                request.getCategory().trim()
        );

        document.setSourceDepartment(
                trimToNull(
                        request.getSourceDepartment()
                )
        );

        document.setSourceUrl(
                trimToNull(
                        request.getSourceUrl()
                )
        );

        document.setPublishedAt(
                request.getPublishedAt()
        );

        document.setEffectiveAt(
                request.getEffectiveAt()
        );

        document.setExpiresAt(
                request.getExpiresAt()
        );
        document.setReviewedAt(request.getReviewedAt());
        document.setReviewAfter(request.getReviewAfter());
        document.setReviewNote(trimToNull(request.getReviewNote()));

        document.setStatus("PUBLISHED");
        document.setContentHash(contentHash);
        document.setRawContent(normalizedContent);

        return document;
    }

    private boolean sameReview(KnowledgeDocument left, KnowledgeDocument right) {
        return Objects.equals(left.getReviewedAt(), right.getReviewedAt())
                && Objects.equals(left.getReviewAfter(), right.getReviewAfter())
                && Objects.equals(left.getReviewNote(), right.getReviewNote());
    }

    private void validateReview(KnowledgeDocument document) {
        if (document.getReviewNote() != null && document.getReviewNote().length() > 1000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "核读依据不能超过1000个字符");
        if (document.getReviewAfter() != null && (document.getReviewedAt() == null
                || !document.getReviewAfter().isAfter(document.getReviewedAt())))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "计划复核时间须晚于实际核读时间");
        if (document.getReviewedAt() != null && document.getReviewedAt().isAfter(LocalDateTime.now(ZoneId.of("Asia/Shanghai"))))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "实际核读时间不能晚于现在");
        if (document.getReviewedAt() != null && trimToNull(document.getReviewNote()) == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "填写本次核读依据，不能仅填写复核日期");
        if (document.getEffectiveAt() != null && document.getExpiresAt() != null && !document.getExpiresAt().isAfter(document.getEffectiveAt()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "资料失效时间必须晚于生效时间");
    }

    private String reviewDetails(KnowledgeDocument before, KnowledgeDocument after) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("before", reviewSnapshot(before)); value.put("after", reviewSnapshot(after));
        try { return new ObjectMapper().writeValueAsString(value); }
        catch (JsonProcessingException impossible) { throw new IllegalStateException("资料复核审计序列化失败", impossible); }
    }

    private Map<String, Object> reviewSnapshot(KnowledgeDocument document) {
        if (document == null) return null;
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("publishedAt", Objects.toString(document.getPublishedAt(), null));
        value.put("effectiveAt", Objects.toString(document.getEffectiveAt(), null));
        value.put("expiresAt", Objects.toString(document.getExpiresAt(), null));
        value.put("reviewedAt", Objects.toString(document.getReviewedAt(), null));
        value.put("reviewAfter", Objects.toString(document.getReviewAfter(), null));
        value.put("reviewNote", document.getReviewNote()); value.put("sourceUrl", document.getSourceUrl());
        value.put("contentHash", document.getContentHash());
        return value;
    }

    private int splitAndSaveChunks(
            Long documentId,
            String documentTitle,
            String content) {

        List<String> slices = sliceSemantically(content, documentTitle);
        int chunkIndex = 0;
        for (String slice : slices) {
            if (!slice.isEmpty()) {
                saveChunk(documentId, chunkIndex, slice);
                chunkIndex++;
            }
        }
        return chunkIndex;
    }

    static List<String> sliceSemantically(String content, String documentTitle) {
        if (content == null || content.isBlank()) {
            return List.of();
        }
        String text = content.trim();
        String titleAnchor = (documentTitle == null || documentTitle.isBlank())
                ? "" : "【" + documentTitle.trim() + "】";
        if (text.length() <= CHUNK_SIZE) {
            return List.of(text);
        }

        List<String> chunks = new java.util.ArrayList<>();
        int start = 0;
        int len = text.length();
        while (start < len) {
            int maxEnd = Math.min(start + CHUNK_SIZE, len);
            int end = maxEnd;
            if (maxEnd < len) {
                end = findSemanticBreak(text, start, maxEnd);
            }
            String piece = text.substring(start, end).trim();
            if (!piece.isEmpty()) {
                // Inject document title context on continuation chunks if not already present
                if (!chunks.isEmpty() && !titleAnchor.isEmpty()
                        && !piece.contains(documentTitle.trim())) {
                    piece = titleAnchor + "\n" + piece;
                }
                chunks.add(piece);
            }
            if (end >= len) {
                break;
            }
            int nextStart = Math.max(start + 1, end - CHUNK_OVERLAP);
            // Snap overlap start forward to a clean line/sentence boundary when nearby
            int snapped = snapOverlapStart(text, nextStart, end);
            start = snapped < end ? snapped : nextStart;
        }
        return chunks;
    }

    private static int findSemanticBreak(String text, int start, int maxEnd) {
        int floor = Math.min(maxEnd, start + MIN_CHUNK_BREAK);
        // 1. Prefer paragraph break (\n\n)
        int para = text.lastIndexOf("\n\n", maxEnd);
        if (para >= floor) return para + 2;
        // 2. Prefer line break (\n) — catches Markdown headings, clause starts (第一条 / 一、 / 1.)
        int line = text.lastIndexOf('\n', maxEnd);
        if (line >= floor) return line + 1;
        // 3. Prefer sentence boundary (。！？；.!?)
        for (int i = maxEnd - 1; i >= floor; i--) {
            char ch = text.charAt(i);
            if (ch == '。' || ch == '！' || ch == '？' || ch == '；' || ch == ';' || ch == '!' || ch == '?') {
                return i + 1;
            }
        }
        // 4. Prefer clause comma
        for (int i = maxEnd - 1; i >= floor; i--) {
            char ch = text.charAt(i);
            if (ch == '，' || ch == ',') {
                return i + 1;
            }
        }
        return maxEnd;
    }

    private static int snapOverlapStart(String text, int rawStart, int end) {
        int lookAheadLimit = Math.min(end - 1, rawStart + 40);
        for (int i = rawStart; i < lookAheadLimit; i++) {
            char ch = text.charAt(i);
            if (ch == '\n' || ch == '。' || ch == '！' || ch == '？' || ch == '；') {
                return i + 1;
            }
        }
        return rawStart;
    }

    private void saveChunk(
            Long documentId,
            Integer chunkIndex,
            String content) {

        KnowledgeChunk chunk =
                new KnowledgeChunk();

        chunk.setDocumentId(documentId);
        chunk.setChunkIndex(chunkIndex);
        chunk.setContent(content);
        chunk.setCharCount(
                content.codePointCount(
                        0,
                        content.length()
                )
        );
        chunk.setTokenCount(null);

        int affectedRows =
                chunkMapper.insert(chunk);

        if (affectedRows != 1) {
            throw new IllegalStateException(
                    "知识库片段保存失败"
            );
        }
    }

    private String normalizeContent(
            String content) {

        return content
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .trim();
    }

    private String calculateSha256(
            String content) {

        try {
            MessageDigest digest =
                    MessageDigest.getInstance(
                            "SHA-256"
                    );

            byte[] hash =
                    digest.digest(
                            content.getBytes(
                                    StandardCharsets.UTF_8
                            )
                    );

            return HexFormat.of()
                    .formatHex(hash);

        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "当前Java环境不支持SHA-256",
                    exception
            );
        }
    }

    private String trimToNull(
            String value) {

        if (value == null || value.isBlank()) {
            return null;
        }

        return value.trim();
    }
}
