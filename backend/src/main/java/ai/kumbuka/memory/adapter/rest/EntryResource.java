/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.adapter.rest;

import ai.kumbuka.memory.adapter.payload.AssistantPayloads;
import ai.kumbuka.memory.adapter.payload.Payloads;
import ai.kumbuka.memory.domain.EntryAddress;
import ai.kumbuka.memory.domain.IdempotencyKey;
import ai.kumbuka.memory.domain.MemoryException;
import ai.kumbuka.memory.domain.MemoryService;
import ai.kumbuka.memory.domain.EntryListing;
import ai.kumbuka.memory.surface.AddressParser;
import ai.kumbuka.memory.surface.ArgumentName;
import ai.kumbuka.memory.surface.AssistantVerb;
import ai.kumbuka.memory.surface.CallerActor;
import ai.kumbuka.memory.surface.SurfaceException;
import ai.kumbuka.memory.surface.VerbSurface;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import io.quarkus.security.Authenticated;
import io.vertx.core.http.HttpServerRequest;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.EntityTag;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriBuilder;
import jakarta.ws.rs.core.UriInfo;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The verbs, as HTTP.
 *
 * <h2>This is a front door, not an inner leg</h2>
 *
 * The community edition has no facade and addresses the services directly, so
 * this surface is the published contract of a copyleft-licensed product from
 * its first day. That is the reason for the strictness about form and closure:
 * a route added here casually is a route somebody depends on.
 *
 * <h2>The path is the address space</h2>
 *
 * The scheme is not part of the path — it is the routing decision one layer
 * out — so what this service sees is {@code {scope}/{selector}/{id}}. Three
 * depths, and each one offers exactly what the verb set has at it; the two
 * literal paths are {@link DeclarationResource} and {@link WhoamiResource}:
 *
 * <pre>
 *   GET    /api/{scope}                     query, over every selector
 *   GET    /api/{uuid}                      read, by technical address
 *   POST   /api/{scope}:digest              digest
 *   GET    /api/{scope}/{selector}          query, inside one selector
 *   POST   /api/{scope}/{selector}          create
 *   GET    /api/{scope}/{selector}/{id}     read
 *   PATCH  /api/{scope}/{selector}/{id}     update
 *   POST   /api/{scope}/{selector}/{id}:withdraw   withdraw
 *   POST   /api/{scope}/{selector}/{id}:tag_attach tag_attach, body {"tag": …}
 *   POST   /api/{scope}/{selector}/{id}:tag_detach tag_detach, body {"tag": …}
 * </pre>
 *
 * <h2>Expression, not offering</h2>
 *
 * REST conventions are followed in how a verb is expressed and not in what is
 * offered: what the verb set lacks is not offered even where the convention
 * expects it. There is no DELETE on an entry — a withdrawal is an act of this
 * service with an edition-dependent effect, not the removal of a resource —
 * and a verb addressed at the wrong depth answers 405 rather than being routed
 * somewhere plausible.
 *
 * <p>The acts themselves are in {@link VerbSurface}. This class holds their
 * HTTP expression and nothing else, so an addition here would be an addition
 * with no act behind it.
 *
 * <h2>The surface a call answers in</h2>
 *
 * An answer names calls — {@code next} on every entry, {@code attempted} on a
 * refusal — and a call has a name per surface. Without the
 * {@code Kumbuka-Surface} header that is this one. With
 * {@code Kumbuka-Surface: assistant} a hop that publishes these calls as
 * assistant tools and reaches this service over REST says so, and every call
 * answers in the assistant surface's projection: its {@code next} names
 * {@code memory_read}, its refusals are worded and shaped as the service's
 * own MCP adapter words and shapes them (C14.4). Any other value is refused
 * by {@link SurfaceHeaderFilter} before anything is read. The header is not
 * an argument of the call and grants nothing.
 *
 * <h2>Why the class carries a transaction, and binds no tenant</h2>
 *
 * Every method here calls exactly one verb of the surface, which joins this
 * transaction rather than opening its own, so a write commits only once its
 * answer is built, as {@code ToolTransaction} holds it for MCP. Opening the
 * transaction reaches no database.
 *
 * <p>The tenant is bound by the verb surface, which is {@code @TenantBound},
 * inside this transaction and after the method has named its call. Bound
 * here, before the method body, the binding is the first statement of the
 * call: with the database gone it failed before the call was named, and the
 * catch-all answered {@code UNEXPECTED_FAILURE} without {@code data.attempted}.
 */
@Path("/api")
@Authenticated
@Transactional
@Produces(MediaType.APPLICATION_JSON)
public class EntryResource {

    /** The header that carries the idempotency key of {@code create} on this surface (C10.4). */
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    @Inject VerbSurface verbs;
    @Inject CallerActor caller;
    @Inject ObjectMapper json;
    @Inject RestCall call;

    // ======================================================================
    // Scope depth
    // ======================================================================

    /**
     * GET at scope depth: {@code query} over every selector, or {@code read}
     * by technical address.
     *
     * <p>One route and two readings, because the address space has two things
     * that stand in this position: a scope name, and the uuid of the technical
     * address {@code memory://<uuid>}, which carries no scope by definition.
     * They are told apart by form — a uuid parses as one and a scope slug of
     * the platform's shape does not — and the split is written here rather
     * than hidden behind two registrations that would silently overlap.
     *
     * <p>A technical read with query parameters is refused rather than served
     * with them ignored: it addresses one entry, so there is nothing for a
     * filter to narrow, and a parameter accepted and discarded is the failure
     * the refusal of unknown arguments exists to prevent.
     */
    @GET
    @Path("{segment}")
    public Response scopeGet(@PathParam("segment") String segment, @Context UriInfo uri) {
        Optional<UUID> technical = AddressParser.technicalAddress(segment);
        if (technical.isPresent()) {
            call.is(AssistantVerb.READ);
            refuseQueryParameters(uri);
            return answer(verbs.readTechnical(caller.current(), technical.get()));
        }
        return query(segment, null, uri);
    }

    /**
     * POST at scope depth: the compound reads, in colon notation.
     *
     * <p>A segment with no colon is a plain scope address, and POST is not
     * something a scope offers: an entry is created under a selector, so the
     * address a create is posted to is one segment longer. 405 with
     * {@code Allow}, and not 404 — the scope may well exist.
     */
    @POST
    @Path("{segment}")
    public Response scopePost(@PathParam("segment") String segment, @Context UriInfo uri,
                              String body) {
        // A scope carries the compound reads in colon notation,
        // 'POST /api/<scope>:digest'. An entry is laid down under a selector,
        // so a create is posted one segment further in.
        CustomMethod.Split at = verbAt(segment, CustomMethod.Depth.SCOPE);

        return switch (at.known()) {
            case DIGEST -> digest(at, uri, body);
            case WITHDRAW, TAG_ATTACH, TAG_DETACH -> throw new IllegalStateException(
                at.verb() + " acts at item depth and cannot arrive here");
        };
    }

    private Response digest(CustomMethod.Split at, UriInfo uri, String body) {
        call.is(AssistantVerb.DIGEST);
        refuseQueryParameters(uri);
        Payloads.DigestRequestPayload request = readClosed(body,
            Payloads.DigestRequestPayload.class, AssistantVerb.DIGEST,
            AssistantVerb.DIGEST.topNames().stream().map(ArgumentName::value)
                .filter(name -> !AssistantVerb.Names.SCOPE.equals(name))
                .toList()).orElse(null);
        return Response.ok(Payloads.DigestPayload.of(
                verbs.digest(caller.current(), at.address(),
                    Payloads.digestTypes(request).orElse(null),
                    Payloads.digestTags(request).orElse(null)))).build();
    }

    // ======================================================================
    // Collection depth
    // ======================================================================

    /**
     * GET at collection depth: {@code query}, inside one selector.
     *
     * <p>The query parameters are passed through raw and are NOT declared as
     * {@code @QueryParam}s. Declaring them here would put the list of
     * filterable names in the adapter, which is a second place for it to be
     * decided; worse, an undeclared parameter would then be silently dropped
     * by the framework, and a silently dropped filter answers with the full
     * set and looks exactly like a correct narrow one. The surface refuses
     * what it does not carry, and refusing is only possible if it gets to see
     * it.
     */
    @GET
    @Path("{scope}/{selector}")
    public Response collectionGet(@PathParam("scope") String scope,
                                  @PathParam("selector") String selector,
                                  @Context UriInfo uri) {
        return query(scope, selector, uri);
    }

    /**
     * POST at collection depth: {@code create}.
     *
     * <p>The body arrives as text and is deserialised only once the shape is
     * known. That order is what makes the 405 reachable: a typed body
     * parameter is deserialised before the method is entered, so a verb
     * wrongly addressed at a collection would answer 415 about its content
     * type instead of 405 about its address — a refusal about the wrong thing
     * entirely.
     */
    @POST
    @Path("{scope}/{selector}")
    public Response collectionPost(@PathParam("scope") String scope,
                                   @PathParam("selector") String segment,
                                   @Context HttpServerRequest request,
                                   @Context UriInfo uri,
                                   String body) {
        CustomMethod.split(segment, CustomMethod.Depth.COLLECTION).ifPresent(at -> {
            throw new SurfaceException(SurfaceException.Reason.VERB_NOT_CARRIED,
                CustomMethod.Depth.COLLECTION.allow(), CustomMethod.Depth.COLLECTION.carried());
        });

        call.is(AssistantVerb.CREATE);
        refuseQueryParameters(uri);
        VerbSurface.NewEntry values = Payloads.newEntry(readClosed(body,
            Payloads.CreateRequestPayload.class, AssistantVerb.CREATE,
            List.of(AssistantVerb.FIELDS)).orElse(null));
        String key = values.key();
        if (key != null && EntryAddress.isAddressable(key)) {
            call.aimsAt(EntryAddress.ofKey(scope, key).canonical());
        }
        VerbSurface.Answer answer = verbs.create(caller.current(), scope, segment, values,
            idempotencyKeyOf(request));

        return tagged(Response
            .created(UriBuilder.fromResource(EntryResource.class)
                .path("{scope}/{selector}/{id}")
                .build(scope, answer.entry().address().selector(),
                    answer.entry().address().id()))
            .entity(entity(answer)), answer);
    }

    // ======================================================================
    // Item depth
    // ======================================================================

    /** GET at item depth: {@code read}. */
    @GET
    @Path("{scope}/{selector}/{id}")
    public Response read(@PathParam("scope") String scope,
                         @PathParam("selector") String selector,
                         @PathParam("id") String id,
                         @Context UriInfo uri) {
        call.is(AssistantVerb.READ);
        call.aimsAt(new EntryAddress(scope, selector, id).canonical());
        refuseQueryParameters(uri);
        return answer(verbs.read(caller.current(),
            new AddressParser.Parts(scope, selector, id)));
    }

    /**
     * PATCH at item depth: {@code update}.
     *
     * <p>PATCH and not PUT: the body names the fields that change and says
     * nothing about the others, which is what a partial write is. The conflict
     * token travels as {@code If-Match}, where HTTP already puts the
     * precondition of a write — a token in the body would be a value of the
     * entry, which it is not.
     */
    @PATCH
    @Path("{scope}/{selector}/{id}")
    public Response update(@PathParam("scope") String scope,
                           @PathParam("selector") String selector,
                           @PathParam("id") String id,
                           @HeaderParam("If-Match") @Nullable String ifMatch,
                           @Context UriInfo uri,
                           String body) {
        call.is(AssistantVerb.UPDATE);
        call.aimsAt(new EntryAddress(scope, selector, id).canonical());
        refuseQueryParameters(uri);
        VerbSurface.Answer answer = verbs.update(caller.current(),
            new AddressParser.Parts(scope, selector, id),
            unquoted(ifMatch).orElse(null),
            Payloads.patch(readClosed(body, Payloads.UpdateRequestPayload.class,
                AssistantVerb.UPDATE, List.of(AssistantVerb.FIELDS)).orElse(null)));
        return answer(answer);
    }

    /**
     * POST at item depth: the transitions, in colon notation.
     *
     * <p>A segment with no colon is a plain item address, and POST is not
     * something an item offers — 405 with {@code Allow}, for the same reason
     * the collection refuses a compound read: what the verb set lacks is not
     * offered even where the convention expects it.
     */
    @POST
    @Path("{scope}/{selector}/{id}")
    public Response itemPost(@PathParam("scope") String scope,
                             @PathParam("selector") String selector,
                             @PathParam("id") String segment,
                             @HeaderParam("If-Match") @Nullable String ifMatch,
                             @Context UriInfo uri,
                             String body) {
        // An entry carries three verbs in colon notation,
        // 'POST /api/<scope>/<selector>/<id>:withdraw', ':tag_attach' and
        // ':tag_detach'. Reading it is a GET and changing it is a PATCH; there
        // is no DELETE, because a withdrawal is an act of this service whose
        // effect the edition decides and not the removal of a resource.
        CustomMethod.Split at = verbAt(segment, CustomMethod.Depth.ITEM);

        return switch (at.known()) {
            case WITHDRAW -> withdraw(scope, selector, at, uri, ifMatch, body);
            case TAG_ATTACH -> tag(AssistantVerb.TAG_ATTACH, scope, selector, at, uri, body);
            case TAG_DETACH -> tag(AssistantVerb.TAG_DETACH, scope, selector, at, uri, body);
            case DIGEST -> throw new IllegalStateException(
                "digest acts at scope depth and cannot arrive here");
        };
    }

    /**
     * {@code tag_attach} and {@code tag_detach}: the token in the body as
     * {@code {"tag": "…"}}, read closed, and no conflict token, because the
     * entry's own row is not written. The answer is the entry as read answers
     * it, its tags among its fields, tagged with its conflict token, which the
     * call left where it was.
     */
    private Response tag(AssistantVerb verb, String scope, String selector,
                         CustomMethod.Split at, UriInfo uri, @Nullable String body) {
        call.is(verb);
        call.aimsAt(new EntryAddress(scope, selector, at.address()).canonical());
        refuseQueryParameters(uri);
        String tag = Payloads.tagOf(verb, readTag(body, verb).orElse(null));
        AddressParser.Parts parts = new AddressParser.Parts(scope, selector, at.address());
        return answer(verb == AssistantVerb.TAG_ATTACH
            ? verbs.tagAttach(caller.current(), parts, tag)
            : verbs.tagDetach(caller.current(), parts, tag));
    }

    /**
     * {@code withdraw}: the address in the path, the conflict token in
     * {@code If-Match}, and a body that declares nothing, read closed so that
     * a member in it is refused rather than dropped (C7.8). An absent or empty
     * body is a withdrawal like any other.
     */
    private Response withdraw(String scope, String selector, CustomMethod.Split at,
                              UriInfo uri, @Nullable String ifMatch, @Nullable String body) {
        call.is(AssistantVerb.WITHDRAW);
        call.aimsAt(new EntryAddress(scope, selector, at.address()).canonical());
        refuseQueryParameters(uri);
        readClosed(body, Payloads.WithdrawRequestPayload.class, AssistantVerb.WITHDRAW,
            List.of());
        MemoryService.Withdrawn withdrawn = verbs.withdraw(caller.current(),
            new AddressParser.Parts(scope, selector, at.address()),
            unquoted(ifMatch).orElse(null));
        return Response.ok(call.assistant()
            ? AssistantPayloads.AssistantWithdrawnPayload.of(withdrawn)
            : Payloads.WithdrawnPayload.of(withdrawn)).build();
    }

    // ======================================================================
    // Dressing a result in HTTP
    // ======================================================================

    private Response answer(VerbSurface.Answer answer) {
        return tagged(Response.ok(entity(answer)), answer);
    }

    /** An answer about one entry, on the surface the caller names. */
    private Object entity(VerbSurface.Answer answer) {
        return call.assistant()
            ? AssistantPayloads.AssistantEntryPayload.of(answer.entry())
            : Payloads.EntryPayload.of(answer);
    }

    /**
     * {@code query}, answered on the surface the caller names.
     *
     * <p>The answer is deliberately untagged: the conflict token is a
     * per-entry value and a listing has no single one. A tag over the set
     * would be a token a caller could send back on a field write, which is a
     * token about the wrong thing. Every entry of the listing carries its own.
     */
    private Response query(String scope, @Nullable String selector, UriInfo uri) {
        call.is(AssistantVerb.QUERY);
        EntryListing page = verbs.query(caller.current(), scope, selector,
            Payloads.query(parametersOf(uri)));
        return Response.ok(call.assistant()
            ? AssistantPayloads.AssistantPagePayload.of(page)
            : Payloads.PagePayload.of(page)).build();
    }

    private static Response tagged(Response.ResponseBuilder response,
                                   VerbSurface.Answer answer) {
        return response.tag(new EntityTag(answer.entry().conflictToken())).build();
    }

    // ======================================================================
    // Reading the call
    // ======================================================================

    /**
     * The verb a segment names at a depth, or a 405 that says what is carried.
     *
     * <p>Both failures are 405 and neither is 404. A segment with no colon
     * resolved as an address and the method is what the address does not
     * offer; a colon naming an unknown verb resolved too, and what did not
     * exist is the verb. A 404 in either case would send the caller looking
     * for the object.
     */
    private static CustomMethod.Split verbAt(String segment, CustomMethod.Depth depth) {
        return CustomMethod.split(segment, depth)
            .filter(CustomMethod.Split::isKnown)
            .orElseThrow(() -> new SurfaceException(
                segment.indexOf(CustomMethod.SEPARATOR) < 0
                    ? SurfaceException.Reason.ADDRESS_TRUNCATED
                    : SurfaceException.Reason.VERB_NOT_CARRIED, depth.allow(), depth.carried()));
    }

    /**
     * The query parameters, flattened to one value per name, for the binding
     * that checks their form (C1.2).
     *
     * <p>The last value of a repeated parameter wins, and the choice is
     * arbitrary — what matters is that it is made here and not by whichever
     * part of the framework happened to read it first. A repeated filter is a
     * caller mistake either way, and the surface refuses the names it does not
     * carry rather than the shapes it does not expect.
     */
    private static Map<String, String> parametersOf(UriInfo uri) {
        Map<String, String> flattened = new LinkedHashMap<>();
        MultivaluedMap<String, String> raw = uri.getQueryParameters();
        raw.forEach((name, values) -> flattened.put(name,
            values.isEmpty() ? "" : values.get(values.size() - 1)));
        return flattened;
    }

    /**
     * Refuses every query parameter on a call that declares none: every call
     * but {@code query}, whose parameters are its arguments.
     *
     * <p>{@code ARGUMENT_UNKNOWN} with 400, as for any argument a verb does not
     * declare (DEC-0042, C7.8): a read, a write and a compound read take their
     * arguments from the path, the headers and the body, and that is
     * decidable from the verb alone, without a scope (C1.3). {@code accepts}
     * lists the names the call takes as parameters, which are none; the names
     * sent are the caller's input and are repeated nowhere (DEC-0043 R19).
     */
    private static void refuseQueryParameters(UriInfo uri) {
        if (!uri.getQueryParameters().isEmpty()) {
            throw MemoryException.undeclared(List.of());
        }
    }

    /**
     * The idempotency key out of its header, read from the request itself.
     *
     * <p>{@code @HeaderParam} hands an empty header value over as no header,
     * and an empty key is a key of the wrong form, not an absent one (C10.4):
     * only a header left out is no key. The value carries no leading or
     * trailing whitespace (RFC 9110, section 5.5), so a header of spaces
     * arrives empty.
     */
    private static IdempotencyKey idempotencyKeyOf(HttpServerRequest request) {
        return IdempotencyKey.of(request.headers().get(IDEMPOTENCY_KEY));
    }

    /**
     * The conflict token out of an {@code If-Match} header.
     *
     * <p>An entity tag travels quoted, and a caller that read the token out of
     * an answer body sends it unquoted. Both are accepted and the quotes are
     * stripped, because refusing one of them would be refusing a caller for
     * following the other half of the same contract.
     */
    private static Optional<String> unquoted(@Nullable String ifMatch) {
        if (ifMatch == null) {
            return Optional.empty();
        }
        String trimmed = ifMatch.trim();
        if (trimmed.startsWith("W/")) {
            trimmed = trimmed.substring(2).trim();
        }
        if (trimmed.length() >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return Optional.of(trimmed.substring(1, trimmed.length() - 1));
        }
        return Optional.of(trimmed);
    }

    /**
     * The body of a {@code create}, an {@code update}, a {@code withdraw} or a
     * {@code digest}, read closed: a name the call does not declare, at the top level of the
     * body or inside {@code fields}, is refused by name as
     * {@code ARGUMENT_UNKNOWN} with what that level accepts, never read and
     * dropped (DEC-0042, C7.8). Decidable from the call alone, so it falls
     * before the scope is resolved (C1.3). The names fixed for the life of an
     * entry stay readable here, and are refused as such once the scope is
     * resolved. An absent body is empty rather than an error: the verb
     * refuses a missing body where it needs one, with a message that says
     * what was missing.
     *
     * @param topLevel the names the top level of the body declares
     */
    private <T> Optional<T> readClosed(@Nullable String body, Class<T> shape,
                                       AssistantVerb verb, List<String> topLevel) {
        if (body == null || body.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(json.readerFor(shape)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .readValue(body));
        } catch (UnrecognizedPropertyException unknown) {
            // The name that arrived is the caller's input and is repeated
            // nowhere; the refusal lists what the level declares instead.
            boolean inFields = unknown.getPath().size() > 1;
            throw MemoryException.undeclared(inFields
                ? verb.fieldNames().stream().map(ArgumentName::value).toList()
                : topLevel);
        } catch (JsonProcessingException e) {
            // The parser's message quotes the body it rejected, so it goes
            // nowhere: neither into the refusal nor into this exception.
            throw new SurfaceException(SurfaceException.Reason.PAYLOAD_MALFORMED);
        }
    }

    /**
     * The body of a tag call, read closed: a name beside {@code tag} is
     * refused by name as {@code ARGUMENT_UNKNOWN}, listing {@code tag}, never
     * read and dropped (DEC-0042).
     */
    private Optional<Payloads.TagRequestPayload> readTag(@Nullable String body,
                                                         AssistantVerb verb) {
        if (body == null || body.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(json.readerFor(Payloads.TagRequestPayload.class)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .readValue(body));
        } catch (UnrecognizedPropertyException unknown) {
            throw MemoryException.undeclared(verb.topNames().stream()
                .map(ArgumentName::value)
                .filter(AssistantVerb.Names.TAG::equals)
                .toList());
        } catch (JsonProcessingException e) {
            throw new SurfaceException(SurfaceException.Reason.PAYLOAD_MALFORMED);
        }
    }
}
