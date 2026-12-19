package com.baobab.server.home;

import com.baobab.core.home.BaobabAppHomes;
import com.baobab.core.home.BaobabAppHomes.Home;
import com.baobab.core.home.BaobabAppHomes.Level;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** An app's home for the signed-in person, the copies they may change, and what its blocks show. */
@RestController
@RequestMapping("/api/system/apps")
@RequiredArgsConstructor
public class AppHomeController {
    private final BaobabAppHomes homes;

    /** What a page asks for: its Number and List blocks. */
    public record DataRequest(List<Map<String, Object>> blocks) {
    }

    @GetMapping("/{appId}/home")
    public Home home(@PathVariable String appId) {
        return homes.home(appId);
    }

    @PutMapping("/{appId}/home")
    public Home save(@PathVariable String appId, @RequestParam(defaultValue = "USER") Level level, @RequestBody Map<String, Object> page) {
        return homes.save(appId, level, page);
    }

    @DeleteMapping("/{appId}/home")
    public Home reset(@PathVariable String appId, @RequestParam(defaultValue = "USER") Level level) {
        return homes.reset(appId, level);
    }

    /** Reads only, but as a POST: filters can be longer than an address allows. */
    @PostMapping("/home/data")
    public Map<String, Map<String, Object>> data(@RequestBody DataRequest request) {
        return homes.data(request.blocks());
    }
}
