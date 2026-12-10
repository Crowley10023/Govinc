package com.govinc.process.action;

import com.govinc.process.definition.graph.GraphNode;
import com.govinc.process.definition.graph.ProcessGraphCodec;
import com.govinc.process.engine.ProcessContextLoader;
import com.govinc.process.engine.ProcessRun;
import com.govinc.process.engine.ProcessRunRepository;
import com.govinc.process.entity.ProcessContext;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/** Who may decide an approval: the users behind the node's approver reference, the process owner when none is set. */
@Service
public class ApprovalService {

    @Autowired
    private ProcessRunRepository runRepository;
    @Autowired
    private ProcessGraphCodec codec;
    @Autowired
    private ProcessContextLoader contextLoader;
    @Autowired
    private ReferenceResolver references;

    public List<User> approvers(ProcessRun run, String nodeId) {
        Optional<GraphNode> node = codec.parse(run.getVersion().getGraphJson()).node(nodeId);
        String reference = node.map(n -> n.text("approver")).orElse(null);
        if (reference == null || reference.isBlank()) {
            User owner = run.getVersion().getActivatedBy();
            return owner == null ? List.of() : List.of(owner);
        }
        Optional<ProcessContext> context = contextLoader.load(run);
        return context.map(ctx -> references.users(reference, ctx)).orElse(List.of());
    }

    public boolean canDecide(User user, Long runId, String nodeId) {
        if (user == null || user.getId() == null) {
            return false;
        }
        return runRepository.findById(runId)
                .map(run -> approvers(run, nodeId).stream().anyMatch(a -> user.getId().equals(a.getId()))).orElse(false);
    }
}
