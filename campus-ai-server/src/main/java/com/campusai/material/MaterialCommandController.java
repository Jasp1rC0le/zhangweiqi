package com.campusai.material;

import com.campusai.dto.CreateKnowledgeSubmissionRequest;
import com.campusai.service.KnowledgeSubmissionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/material-actions")
public class MaterialCommandController {
    private final MaterialCommandService commands;
    private final KnowledgeSubmissionService submissions;
    public MaterialCommandController(MaterialCommandService commands, KnowledgeSubmissionService submissions) {
        this.commands = commands;
        this.submissions = submissions;
    }
    public record KnowledgeRequest(@NotNull String requestId,@NotNull @Valid CreateKnowledgeSubmissionRequest payload){}
    public record Capabilities(boolean durableReceipts){}
    @GetMapping("/capabilities") public ResponseEntity<Capabilities> capabilities(@RequestAttribute("currentUserId") Long user){
        commands.actor(user,false);return result(new Capabilities(commands.available()));
    }
    @GetMapping("/requests/{id}") public ResponseEntity<MaterialCommandService.Receipt> read(@RequestAttribute("currentUserId") Long user,@PathVariable String id){
        return result(commands.read(user,id));
    }
    @PostMapping("/knowledge") public ResponseEntity<MaterialCommandService.Receipt> knowledge(@RequestAttribute("currentUserId") Long user,@Valid @RequestBody KnowledgeRequest input){
        return result(commands.execute(user,input.requestId(),"KNOWLEDGE_SUBMISSION",input.payload(),()->submissions.submit(user,input.payload())));
    }
    private static <T> ResponseEntity<T> result(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
}
