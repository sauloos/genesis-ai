package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.orders.OrderException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Removing an item the client made from their Brand kit, with the delete guard: when live products
 * print it (their artwork is the item, or was made from it), removal is refused until the client
 * chooses "Retire N products and remove". Nothing is ever deleted: the item is archived (hidden
 * unless "show all" is on) and the products are retired, so ordered artwork stays for reorders and
 * the partner's records.
 */
@Service
public class KitItemRemoval {

    public record UsingProduct(String id, String name, String status) {}

    public record Check(String assetId, String label, List<UsingProduct> products) {}

    private final ClientAssetRepository assets;
    private final ClientResourceRepository resources;
    private final ProductService products;

    public KitItemRemoval(ClientAssetRepository assets, ClientResourceRepository resources, ProductService products) {
        this.assets = assets;
        this.resources = resources;
        this.products = products;
    }

    /** What removing this item would touch. */
    public Check check(String clientRef, String assetId) {
        ClientAsset a = own(clientRef, assetId);
        return new Check(a.getId(), a.getLabel(), using(clientRef, a.getId()));
    }

    /**
     * Archives the item. With live products using it, {@code retireProducts} must be true, and
     * {@code expected} (the count the client was shown) must still match, or nothing changes.
     */
    @Transactional
    public Check remove(String clientRef, String assetId, boolean retireProducts, Integer expected) {
        ClientAsset a = own(clientRef, assetId);
        List<UsingProduct> using = using(clientRef, a.getId());
        if (!using.isEmpty()) {
            if (!retireProducts) {
                throw OrderException.conflict(using.size() == 1
                    ? "One of your products uses this. Retire it to remove this from your Brand kit."
                    : using.size() + " of your products use this. Retire them to remove this from your Brand kit.");
            }
            if (expected == null || expected != using.size()) {
                throw OrderException.conflict("Your products changed since you looked. Check again before removing this.");
            }
            using.forEach(p -> products.retire(clientRef, p.id()));
        }
        if (!ClientAsset.STAGE_ARCHIVED.equals(a.getStage())) {
            a.setStage(ClientAsset.STAGE_ARCHIVED);
            a.setUpdatedAt(Instant.now());
            assets.save(a);
        }
        return new Check(a.getId(), a.getLabel(), using);
    }

    /** Live products whose artwork is this asset or was made from it. */
    List<UsingProduct> using(String clientRef, String assetId) {
        Set<String> artwork = new HashSet<>();
        artwork.add(assetId);
        for (ClientAsset d : assets.findByDerivedFrom(assetId)) {
            if (clientRef.equals(d.getClientRef())) artwork.add(d.getId());
        }
        List<UsingProduct> out = new ArrayList<>();
        for (ClientResource r : resources.findByClientRefOrderByCreatedAtDesc(clientRef)) {
            if (r.getRetiredAt() != null || r.getAssetId() == null || !artwork.contains(r.getAssetId())) continue;
            ProductService.Product p = products.get(clientRef, r.getId());
            out.add(new UsingProduct(p.id(), p.name(), p.status()));
        }
        return out;
    }

    private ClientAsset own(String clientRef, String assetId) {
        ClientAsset a = assets.findByIdAndClientRef(assetId == null ? "" : assetId, clientRef)
            .orElseThrow(() -> OrderException.notFound("That item is not in your Brand kit."));
        if (ClientAsset.STAGE_DRAFT.equals(a.getStage()) && a.getTemplateId() != null) {
            throw OrderException.conflict("This is a draft. Discard it from My products instead.");
        }
        return a;
    }
}
