@RestController
@RequestMapping("/api/students")
public class StudentController {
    @Autowired private StudentRepository repo;
    
    @PostMapping
    public Student create(@RequestBody Student student) { return repo.save(student); }
    
    @GetMapping
    public List<Student> getAll() { return repo.findAll(); }
}