This handles the VHL-.YYYY.-.##### logic, ensuring every record has a unique, human-readable ID.

```java
@Service
public class NamingService {
    @Autowired
    private JdbcTemplate jdbcTemplate;

    public String generateName(BaseBResource doc) {
        // 1. Get Naming Rule from Metadata (e.g., VHL-.YYYY.-.#####)
        String rule = getMetadata(doc.getClass()).getNamingRule(); 
        
        // 2. Parse Date Parts
        String prefix = rule.split("\\.")[0]; // "VHL-"
        String year = String.valueOf(LocalDate.now().getYear());
        String currentPrefix = prefix + year + "-"; // "VHL-2026-"

        // 3. Get Atomic Sequence from DB
        Long nextVal = jdbcTemplate.queryForObject(
            "INSERT INTO baobab_series (name, current) VALUES (?, 1) " +
            "ON CONFLICT (name) DO UPDATE SET current = baobab_series.current + 1 " +
            "RETURNING current", 
            Long.class, currentPrefix);

        // 4. Format to ##### (00001)
        return currentPrefix + String.format("%05d", nextVal);
    }
}
```