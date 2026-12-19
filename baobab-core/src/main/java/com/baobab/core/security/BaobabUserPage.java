package com.baobab.core.security;

import com.baobab.core.exception.BaobabValidationException;
import java.util.List;

public record BaobabUserPage(List<BaobabUserProfile> users, String nextCursor, boolean truncated) {
    public BaobabUserPage(List<BaobabUserProfile> users, String nextCursor) { this(users,nextCursor,false); }
    public BaobabUserPage {
        users = users == null ? List.of() : List.copyOf(users);
        if (users.size() > 500) throw new BaobabValidationException("Directory pages cannot exceed 500 users");
    }
}
