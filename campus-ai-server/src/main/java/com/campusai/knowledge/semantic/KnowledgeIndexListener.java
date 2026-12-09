package com.campusai.knowledge.semantic;

import com.campusai.jobs.BackgroundJobRepository;
import com.campusai.mapper.KnowledgeDocumentMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class KnowledgeIndexListener {
    private final BackgroundJobRepository jobs;
    private final KnowledgeDocumentMapper documents;

    public KnowledgeIndexListener(BackgroundJobRepository jobs, KnowledgeDocumentMapper documents) {
        this.jobs = jobs;
        this.documents = documents;
    }

    // Persist the job with the document. A queue failure must roll back the metadata too.
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onImported(KnowledgeIndexRequested event) {
        var document = documents.findByIdAndSchoolId(event.documentId(), event.schoolId());
        if (document == null) throw new IllegalStateException("索引资料不存在，未提交本次资料变更");
        jobs.enqueueKnowledgeIndex(event.schoolId(), event.documentId(), document.getRevisionTag());
    }
}
