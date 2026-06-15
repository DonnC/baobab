package com.baobab.core.service;

import com.baobab.core.document.File;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class FileService extends DocumentService<File> {

    public FileService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, File.class);
    }
}
