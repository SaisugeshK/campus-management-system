package com.college.procurement;

import com.college.procurement.ProcurementService.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/procurement")
public class ProcurementController {

    private final ProcurementService service;

    public ProcurementController(ProcurementService service) {
        this.service = service;
    }

    @GetMapping("/vendors")
    public List<Vendor> vendors() {
        return service.vendors();
    }

    @PostMapping("/vendors")
    @ResponseStatus(HttpStatus.CREATED)
    public Vendor createVendor(@Valid @RequestBody VendorInput body) {
        return service.saveVendor(null, body);
    }

    @PutMapping("/vendors/{id}")
    public Vendor updateVendor(@PathVariable UUID id, @Valid @RequestBody VendorInput body) {
        return service.saveVendor(id, body);
    }

    @GetMapping("/requests")
    public List<Request> requests(@RequestParam(required = false) String status) {
        return service.list(status);
    }

    @PostMapping("/requests")
    @ResponseStatus(HttpStatus.CREATED)
    public Request raise(@Valid @RequestBody RequestInput body) {
        return service.raise(body);
    }

    @GetMapping("/requests/{id}")
    public Request request(@PathVariable UUID id) {
        return service.detail(id);
    }

    @PostMapping("/requests/{id}/cancel")
    public Request cancel(@PathVariable UUID id) {
        return service.cancel(id);
    }

    @PostMapping("/requests/{id}/quotes")
    public Request quote(@PathVariable UUID id, @Valid @RequestBody QuoteInput body) {
        return service.addQuote(id, body);
    }

    @PostMapping("/requests/{id}/order")
    public Request order(@PathVariable UUID id, @Valid @RequestBody OrderInput body) {
        return service.issueOrder(id, body);
    }

    @PostMapping("/requests/{id}/receipts")
    public Request receive(@PathVariable UUID id, @Valid @RequestBody ReceiptInput body) {
        return service.receive(id, body);
    }

    @PostMapping("/requests/{id}/payments")
    public Request pay(@PathVariable UUID id, @Valid @RequestBody PaymentInput body) {
        return service.pay(id, body);
    }

    @GetMapping("/stock")
    public List<StockItem> stock() {
        return service.stock();
    }

    @PostMapping("/stock/{id}/issue")
    public StockItem issue(@PathVariable UUID id, @Valid @RequestBody IssueStockInput body) {
        return service.issueStock(id, body);
    }

    @GetMapping("/assets")
    public List<Asset> assets(@RequestParam(required = false) String status) {
        return service.assets(status);
    }

    @PostMapping("/assets/{id}/events")
    public Asset assetEvent(@PathVariable UUID id, @Valid @RequestBody AssetEventInput body) {
        return service.assetEvent(id, body);
    }
}
