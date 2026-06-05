External API Access (Key & Secret)
To allow external systems to access your modules (e.g., a GPS provider pushing data to the Fleet app), we implement a Service Account model.

The Security Table:

```sql
CREATE TABLE baobab_api_access (
    client_id VARCHAR(50) PRIMARY KEY,
    client_secret_hash TEXT NOT NULL,
    roles JSONB, -- ['fleet_manager', 'api_user']
    documents, --['Accounts',]
    tenant_id UUID,
    is_active BOOLEAN DEFAULT TRUE
);
```


The Custom Security Filter:
We use Spring Security to intercept requests with X-API-KEY and X-API-SECRET.

```Java
public class BaobabApiKeyFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, ...) {
        String apiKey = request.getHeader("X-API-KEY");
        String secret = request.getHeader("X-API-SECRET");

        if (apiKey != null && secret != null) {
            // Validate against baobab_api_access table
            // Set SecurityContext with assigned roles
        }
        filterChain.doFilter(request, response);
    }
}
```