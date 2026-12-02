package studio.timeandtime.claimmap;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Server-side write actions for the status dashboard, kept in the game package
 * so money/item moves stay close to {@link EconomyManager}/{@link AuctionManager}.
 *
 * <p>Every call writes an audit row under {@code actor = "web:<ip>"}. The HTTP
 * layer (CSRF, rate limit) runs first.
 */
public final class WarehouseAdminService {
	/** HTTP-ish outcome so the caller can answer with the right status. */
	public record Outcome(int status, boolean ok, String message, String id) {
		static Outcome ok(String id, String message) {
			return new Outcome(200, true, message, id);
		}

		static Outcome bad(String message) {
			return new Outcome(400, false, message, null);
		}

		static Outcome notFound(String message) {
			return new Outcome(404, false, message, null);
		}

		static Outcome conflict(String message) {
			return new Outcome(409, false, message, null);
		}

		static Outcome disabled() {
			return new Outcome(503, false, "market disabled", null);
		}
	}

	private final ServerWarehouse warehouse;
	private final ServerMarket market;
	private final AuctionManager auctions;
	private final ConsignmentManager consignments;
	private final AuditLog audit;

	public WarehouseAdminService(ServerWarehouse warehouse, ServerMarket market, AuctionManager auctions,
	                             ConsignmentManager consignments, AuditLog audit) {
		this.warehouse = warehouse;
		this.market = market;
		this.auctions = auctions;
		this.consignments = consignments;
		this.audit = audit;
	}

	/** Opens a fixed-price server listing for {@code qty} units of one row. */
	public Outcome sell(String key, int qty, long price, String actor, String ip) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("id", key);
		details.put("qty", qty);
		details.put("price", price);
		Outcome out = doSell(key, qty, price);
		audit(actor, "web.warehouse.sell", details, ip, out.ok());
		return out;
	}

	private Outcome doSell(String key, int qty, long price) {
		if (qty < 1 || price < 1 || price > EconomyManager.MAX_MONEY) {
			return Outcome.bad("qty/price ไม่ถูกต้อง");
		}
		ServerWarehouse.Row row = resolve(key);
		if (row == null) return Outcome.notFound("ไม่พบไอเท็มในคลัง");
		if (row.count() < qty) return Outcome.conflict("สต็อกไม่พอ (มี " + row.count() + ")");
		ServerMarket.CreateOutcome created = market.create(row.key(), row.itemId(), row.itemJson(),
				row.label(), qty, price);
		return switch (created.result()) {
			case OK -> Outcome.ok(created.listingId(),
					"ลงขาย " + qty + " ชิ้น ราคา " + Money.format(price) + " แล้ว");
			case DISABLED -> Outcome.disabled();
			case INSUFFICIENT -> Outcome.conflict("สต็อกไม่พอ");
			default -> Outcome.bad("สร้างรายการไม่สำเร็จ");
		};
	}

	/** Opens a server auction for {@code qty} units of one row. */
	public Outcome auction(String key, int qty, long startPrice, int hours,
	                       String actor, String ip) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("id", key);
		details.put("qty", qty);
		details.put("startPrice", startPrice);
		details.put("hours", hours);
		Outcome out = doAuction(key, qty, startPrice, hours);
		audit(actor, "web.warehouse.auction", details, ip, out.ok());
		return out;
	}

	private Outcome doAuction(String key, int qty, long startPrice, int hours) {
		if (qty < 1 || startPrice < 1 || startPrice > EconomyManager.MAX_MONEY) {
			return Outcome.bad("qty/startPrice ไม่ถูกต้อง");
		}
		ServerWarehouse.Row row = resolve(key);
		if (row == null) return Outcome.notFound("ไม่พบไอเท็มในคลัง");
		if (row.count() < qty) return Outcome.conflict("สต็อกไม่พอ (มี " + row.count() + ")");

		String ref = "wa_" + System.nanoTime();
		if (!warehouse.reserveRow(row.key(), qty, ref, "auction")) {
			return Outcome.conflict("สต็อกไม่พอ");
		}
		String itemJson = ServerWarehouse.deliveryJson(row.itemId(), row.itemJson());
		AuctionManager.CreateOutcome created = auctions.createServerAuction(
				itemJson, row.itemId(), qty, row.label(), startPrice, hours);
		if (created.result() != AuctionManager.Result.OK) {
			warehouse.release(ref);
			return created.result() == AuctionManager.Result.DISABLED
					? Outcome.disabled() : Outcome.bad("สร้างประมูลไม่สำเร็จ");
		}
		warehouse.forget(ref);
		return Outcome.ok(created.auctionId(), "ลงประมูล " + qty + " ชิ้น แล้ว");
	}

	/** Cancels a server listing or auction and returns the stock to the warehouse. */
	public Outcome cancel(String kind, String id, String actor, String ip) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("kind", kind);
		details.put("id", id);
		Outcome out = doCancel(kind, id);
		audit(actor, "web.warehouse.cancel", details, ip, out.ok());
		return out;
	}

	private Outcome doCancel(String kind, String id) {
		if (kind == null || id == null || id.isBlank()) return Outcome.bad("kind/id ไม่ถูกต้อง");
		if ("listing".equals(kind)) {
			ServerMarket.Result r = market.cancel(true, id);
			return switch (r) {
				case OK -> Outcome.ok(id, "ยกเลิกและคืนของเข้าคลังแล้ว");
				case NOT_FOUND -> Outcome.notFound("ไม่พบรายการ");
				case CLOSED -> Outcome.conflict("รายการปิดแล้ว");
				case DISABLED -> Outcome.disabled();
				default -> Outcome.bad("ยกเลิกไม่สำเร็จ");
			};
		}
		if ("auction".equals(kind)) {
			AuctionManager.Result r = auctions.adminCancel(id);
			if (r == AuctionManager.Result.OK) {
				moveReturnedToWarehouse(id);
				return Outcome.ok(id, "ยกเลิกประมูลและคืนของเข้าคลังแล้ว");
			}
			return switch (r) {
				case NOT_FOUND -> Outcome.notFound("ไม่พบประมูล");
				case CLOSED -> Outcome.conflict("ประมูลปิดแล้ว");
				case DISABLED -> Outcome.disabled();
				default -> Outcome.bad("ยกเลิกประมูลไม่สำเร็จ");
			};
		}
		return Outcome.bad("kind ต้องเป็น listing หรือ auction");
	}

	/**
	 * Ends an ACTIVE server auction immediately: the highest bidder wins and is
	 * delivered the item now, or the item goes back to the warehouse when nobody
	 * bid. Unlike {@link #cancel} this never refunds the leading bid — the sale
	 * settles exactly as it would at {@code endsAt}.
	 */
	public Outcome close(String id, String actor, String ip) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("id", id);
		Outcome out = doClose(id);
		audit(actor, "web.warehouse.close", details, ip, out.ok());
		return out;
	}

	private Outcome doClose(String id) {
		if (id == null || id.isBlank()) return Outcome.bad("id ไม่ถูกต้อง");
		AuctionManager.Result r = auctions.closeNow(id);
		if (r == AuctionManager.Result.OK) {
			// No-bid auctions return the item to the consignment store; move it
			// back into the warehouse so there is exactly one copy (bids go to
			// the winner's mailbox and leave no consignment entry).
			moveReturnedToWarehouse(id);
			return Outcome.ok(id, "ปิดประมูลแล้ว");
		}
		return switch (r) {
			case NOT_FOUND -> Outcome.notFound("ไม่พบประมูล");
			case CLOSED -> Outcome.conflict("ประมูลปิดแล้ว");
			case DISABLED -> Outcome.disabled();
			default -> Outcome.bad("ปิดประมูลไม่สําเร็จ");
		};
	}

	/**
	 * A cancelled server auction returns its item to {@link ConsignmentManager};
	 * move that one entry into the warehouse so there is exactly one copy.
	 *
	 * <p>Plain rows are auctioned with a synthesized {@code {"id":...,"count":1}}
	 * JSON; deposit that back as a plain row (null JSON) so it merges with the
	 * normal stock instead of becoming a variant row.
	 */
	private void moveReturnedToWarehouse(String auctionId) {
		for (ConsignmentManager.Entry e : consignments.pending()) {
			if (!ConsignmentManager.SERVER.equals(e.from) || !auctionId.equals(e.auctionId)) continue;
			ConsignmentManager.Entry taken = consignments.take(e.id);
			if (taken != null) {
				String json = taken.itemJson;
				if (ServerWarehouse.deliveryJson(taken.itemId, null).equals(json)) json = null;
				warehouse.depositStack(json, taken.itemId, taken.count, taken.label,
						"auction_cancel", "server");
			}
			return;
		}
	}

	private ServerWarehouse.Row resolve(String key) {
		if (key == null || key.isBlank()) return null;
		ServerWarehouse.Row exact = warehouse.find(key);
		if (exact != null) return exact;
		for (ServerWarehouse.Row row : warehouse.all()) {
			if (row.itemId().equals(key) && (row.itemJson() == null || row.itemJson().isBlank())) {
				return row;
			}
		}
		return null;
	}

	private void audit(String actor, String action, Map<String, Object> details, String ip, boolean ok) {
		if (audit == null) return;
		audit.write(actor, action, details, ip, ok);
	}
}