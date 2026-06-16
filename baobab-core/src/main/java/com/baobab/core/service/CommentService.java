package com.baobab.core.service;

import com.baobab.core.document.Comment;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class CommentService extends DocumentService<Comment> {

    public CommentService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Comment.class);
    }

    @Override
    protected void beforeValidate(Comment doc) {
        doc.setCommentType(requireTrimmed(doc.getCommentType(), "Comment type"));
        doc.setReferenceDoctype(requireTrimmed(doc.getReferenceDoctype(), "Reference document type"));
        doc.setReferenceId(requireTrimmed(doc.getReferenceId(), "Reference document id"));
        doc.setCommentBy(requireTrimmed(doc.getCommentBy(), "Comment author"));
        doc.setContent(requireTrimmed(doc.getContent(), "Comment content"));
    }

    private String requireTrimmed(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new BaobabValidationException(label + " is required.");
        }
        return value.trim();
    }
}
