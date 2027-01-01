package com.baobab.server.auth;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.server.config.BaobabWorkspaceLocator;
import java.nio.file.attribute.PosixFileAttributeView;
import javax.naming.InvalidNameException;
import javax.naming.ldap.LdapName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.*;
import org.springframework.stereotype.Service;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;

/** Deployment-local settings, applied on restart or by Apply now; secrets never leave the server. */
@Service
public class AdSettings {
    public static final String PREFIX="baobab.security.authentication.ad.";
    public static final String FILE="authentication-ad.properties";
    public static final List<String> KEYS=List.of("enabled","url","base","search-base","bind-user","tenant","source","user-filter","domain-scope","certificate-name");
    private static final String PASSWORD="bind-password";
    private final Path path;
    private final Environment environment;
    private final ConfigurableEnvironment active;
    private Properties initial;
    @Autowired
    public AdSettings(ConfigurableEnvironment environment, BaobabWorkspaceLocator locator) {
        this(environment,locator.workspaceRoot().resolve(".baobab").resolve(FILE));
    }
    AdSettings(ConfigurableEnvironment environment,Path path) {
        this.path=path;this.environment=environment;
        active=new StandardEnvironment();
        var names=new ArrayList<String>();active.getPropertySources().forEach(source->names.add(source.getName()));
        names.forEach(active.getPropertySources()::remove);
        environment.getPropertySources().forEach(source->active.getPropertySources().addLast(source));
        initial=read();
        active.getPropertySources().addLast(new PropertiesPropertySource("private-ad-settings",initial));
    }
    public Environment environment() { return active; }
    /** A setting as running now, for the directory connection check. */
    public String running(String key) { return active.getProperty(PREFIX+key,fallback(key)); }
    /** The bind password as saved or running, kept on the server. */
    public String bindPassword() {
        String saved=read().getProperty(PREFIX+PASSWORD,"");
        return saved.isBlank()?active.getProperty(PREFIX+PASSWORD,""):saved;
    }
    /** A setting as saved (or running when not saved). */
    public String saved(String key) { return read().getProperty(PREFIX+key,running(key)); }

    /** Reads the saved file into the running settings; the provider is then rebuilt from them. */
    public synchronized void reload() {
        Properties saved=read();
        active.getPropertySources().replace("private-ad-settings",new PropertiesPropertySource("private-ad-settings",saved));
        initial=saved;
    }
    public boolean manageable() {
        return active.getProperty(PREFIX+"settings-enabled",Boolean.class,false);
    }
    public String managementTenant() { return active.getProperty(PREFIX+"settings-tenant","default"); }
    private Properties read() {
        var result=new Properties();
        if(!Files.exists(path)) return result;
        try(var input=Files.newInputStream(path)) { result.load(input);return result; }
        catch(IOException error) { throw new BaobabConfigurationException("Could not read private AD settings",error); }
    }
    private String fallback(String key) {
        return switch(key) {
            case "enabled" -> "false";
            case "domain-scope" -> "true";
            case "tenant" -> "default";
            case "source" -> "ad";
            case "user-filter" -> "(&(objectClass=user)(!(objectClass=computer))(mail=*))";
            default -> "";
        };
    }
    public synchronized Map<String,Object> view() {
        var stored=read();var result=new LinkedHashMap<String,Object>();boolean pending=!stored.equals(initial);
        for(String key:KEYS) {
            String running=active.getProperty(PREFIX+key,fallback(key));
            String saved=environment.containsProperty(PREFIX+key)?running:stored.getProperty(PREFIX+key,running);
            result.put(key,saved);
        }
        String running=active.getProperty(PREFIX+PASSWORD,"");
        String saved=environment.containsProperty(PREFIX+PASSWORD)?running:stored.getProperty(PREFIX+PASSWORD,running);
        result.put("passwordManagedByDeployment",environment.containsProperty(PREFIX+PASSWORD));
        result.put("hasBindPassword",!saved.isBlank());result.put("restartRequired",pending);
        result.put("activeEnabled",active.getProperty(PREFIX+"enabled",Boolean.class,false));
        result.put("overriddenFields",KEYS.stream().filter(key->stored.containsKey(PREFIX+key) && environment.containsProperty(PREFIX+key)).toList());
        return result;
    }
    public synchronized Map<String,Object> save(Map<String,String> input) {
        if(input.keySet().stream().anyMatch(key->!KEYS.contains(key) && !PASSWORD.equals(key)))
            throw new BaobabValidationException("Unknown AD setting");
        Properties settings=read();
        for(String key:KEYS) {
            String value=input.get(key);
            if(value!=null) settings.setProperty(PREFIX+key,value.trim());
        }
        // Old files may still carry the removed enrol switch; first sign-in always enrols now.
        settings.remove(PREFIX+"provision-on-login");
        String password=input.get(PASSWORD);
        if(password!=null && password.length()>8192) throw new BaobabValidationException("Lookup password exceeds configuration limit");
        if(password!=null && !password.isEmpty()) settings.setProperty(PREFIX+PASSWORD,password);
        // Validate the saved configuration independently, including values supplied by the deployment.
        var effective=new Properties();
        for(String key:KEYS) effective.setProperty(PREFIX+key,settings.getProperty(PREFIX+key,active.getProperty(PREFIX+key,fallback(key))));
        effective.setProperty(PREFIX+PASSWORD,settings.getProperty(PREFIX+PASSWORD,active.getProperty(PREFIX+PASSWORD,"")));
        validate(effective);
        try {
            Files.createDirectories(path.getParent());
            Path temporary=Files.getFileAttributeView(path.getParent(),PosixFileAttributeView.class)!=null
                ?Files.createTempFile(path.getParent(),".ad-settings-",".tmp",PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
                :Files.createTempFile(path.getParent(),".ad-settings-",".tmp");
            try {
                try(var output=Files.newOutputStream(temporary)) { settings.store(output,"Baobab AD settings - private; restart to apply"); }
                Files.move(temporary,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(temporary); }
        } catch(IOException error) { throw new BaobabConfigurationException("Could not save private AD settings",error); }
        return view();
    }
    static void validate(Properties settings) {
        for(String key:KEYS) {
            String value=settings.getProperty(PREFIX+key,"");
            if(value.length()>4096 || value.indexOf('\0')>=0) throw new BaobabValidationException("Invalid AD setting: "+key);
            if(Set.of("enabled","domain-scope").contains(key) && !Set.of("true","false").contains(value))
                throw new BaobabValidationException("AD setting must be true or false: "+key);
        }
        if(!Boolean.parseBoolean(settings.getProperty(PREFIX+"enabled"))) return;
        try {
            var uri=URI.create(settings.getProperty(PREFIX+"url",""));
            if(!"ldaps".equals(uri.getScheme()) || uri.getHost()==null || uri.getRawUserInfo()!=null || uri.getRawQuery()!=null || uri.getRawFragment()!=null || (uri.getRawPath()!=null && !uri.getRawPath().isEmpty()))
                throw new BaobabValidationException("Use an ldaps:// address, such as ldaps://192.168.0.10:636, without a user name or path");
            new LdapName(settings.getProperty(PREFIX+"base",""));
            new LdapName(settings.getProperty(PREFIX+"search-base",""));
        } catch(IllegalArgumentException | InvalidNameException error) { throw new BaobabValidationException("Invalid directory endpoint or base DN",error); }
        for(String key:List.of("bind-user",PASSWORD,"tenant","source","user-filter"))
            if(settings.getProperty(PREFIX+key,"").isBlank()) throw new BaobabValidationException("Required AD setting: "+key);
        if(!settings.getProperty(PREFIX+"source").matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,139}")) throw new BaobabValidationException("Invalid AD identity source");
    }
}
