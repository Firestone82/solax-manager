package me.firestone82.solaxmanager.api;

import me.firestone82.solaxmanager.operation.Operation;
import me.firestone82.solaxmanager.operation.Operations;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** How an action started from the dashboard is getting on, step by step. */
@RestController
@RequestMapping("/api/operations")
public class OperationController {

    private final Operations operations;

    public OperationController(Operations operations) {
        this.operations = operations;
    }

    @GetMapping("/{id}")
    public Operation.View operation(@PathVariable String id) {
        return operations.find(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Akce nenalezena - mohla skončit před hodinou"));
    }
}
