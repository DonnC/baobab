package com.baobab.server.tree;

import com.baobab.core.tree.TreePaths;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Once the server has started, records of tree types that have no path yet are placed in their tree. */
@Component
public class TreePathsAtStart {
    private final TreePaths paths;

    public TreePathsAtStart(TreePaths paths) {
        this.paths = paths;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void fill() {
        paths.fillAtStart();
    }
}
