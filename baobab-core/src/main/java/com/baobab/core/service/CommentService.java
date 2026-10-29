package com.baobab.core.service;

import com.baobab.core.document.Comment;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import static com.baobab.core.utils.BaobabTextUtils.requireText;

@Service
@Slf4j
public class CommentService extends DocumentService<Comment> {

    public CommentService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Comment.class);
    }

    @Override
    protected void beforeValidate(Comment doc) {
        doc.setCommentType(requireText(doc.getCommentType(), "Comment type"));
        doc.setReferenceDoctype(requireText(doc.getReferenceDoctype(), "Reference document type"));
        doc.setReferenceId(requireText(doc.getReferenceId(), "Reference document id"));
        doc.setCommentBy(requireText(doc.getCommentBy(), "Comment author"));
        doc.setContent(requireText(doc.getContent(), "Comment content"));
    }
}
