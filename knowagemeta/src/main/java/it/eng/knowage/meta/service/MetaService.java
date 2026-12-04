/*
 * Knowage, Open Source Business Intelligence suite
 * Copyright (C) 2016 Engineering Ingegneria Informatica S.p.A.
 *
 * Knowage is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Knowage is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package it.eng.knowage.meta.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.flipkart.zjsonpatch.JsonDiff;
import it.eng.knowage.meta.exception.KnowageMetaException;
import it.eng.knowage.meta.generator.GenerationException;
import it.eng.knowage.meta.generator.jpamapping.JpaMappingJarGenerator;
import it.eng.knowage.meta.initializer.BusinessModelInitializer;
import it.eng.knowage.meta.initializer.OlapModelInitializer;
import it.eng.knowage.meta.initializer.PhysicalModelInitializer;
import it.eng.knowage.meta.initializer.descriptor.BusinessViewInnerJoinRelationshipDescriptor;
import it.eng.knowage.meta.initializer.descriptor.CalculatedFieldDescriptor;
import it.eng.knowage.meta.initializer.descriptor.HierarchyDescriptor;
import it.eng.knowage.meta.initializer.descriptor.HierarchyLevelDescriptor;
import it.eng.knowage.meta.initializer.properties.OlapModelPropertiesFromFileInitializer;
import it.eng.knowage.meta.initializer.utils.Pair;
import it.eng.knowage.meta.model.Model;
import it.eng.knowage.meta.model.ModelFactory;
import it.eng.knowage.meta.model.ModelPropertyType;
import it.eng.knowage.meta.model.business.*;
import it.eng.knowage.meta.model.business.impl.BusinessRelationshipImpl;
import it.eng.knowage.meta.model.business.impl.SimpleBusinessColumnImpl;
import it.eng.knowage.meta.model.filter.PhysicalTableFilter;
import it.eng.knowage.meta.model.olap.Dimension;
import it.eng.knowage.meta.model.olap.Hierarchy;
import it.eng.knowage.meta.model.olap.Level;
import it.eng.knowage.meta.model.olap.OlapModel;
import it.eng.knowage.meta.model.physical.PhysicalColumn;
import it.eng.knowage.meta.model.physical.PhysicalForeignKey;
import it.eng.knowage.meta.model.physical.PhysicalModel;
import it.eng.knowage.meta.model.physical.PhysicalTable;
import it.eng.knowage.meta.model.serializer.EmfXmiSerializer;
import it.eng.knowage.meta.model.serializer.ModelPropertyFactory;
import it.eng.knowage.meta.model.util.JXPathContextBuilder;
import it.eng.qbe.utility.CustomFunctionsSingleton;
import it.eng.qbe.utility.CustomizedFunctionsReader;
import it.eng.qbe.utility.DbTypeThreadLocal;
import it.eng.spago.error.EMFUserError;
import it.eng.spago.security.IEngUserProfile;
import it.eng.spagobi.commons.bo.UserProfile;
import it.eng.spagobi.commons.dao.DAOFactory;
import it.eng.spagobi.services.rest.annotations.ManageAuthorization;
import it.eng.spagobi.services.serialization.JsonConverter;
import it.eng.spagobi.tenant.Tenant;
import it.eng.spagobi.tenant.TenantManager;
import it.eng.spagobi.tools.catalogue.bo.Content;
import it.eng.spagobi.tools.catalogue.bo.MetaModel;
import it.eng.spagobi.tools.catalogue.dao.IMetaModelsDAO;
import it.eng.spagobi.tools.datasource.bo.IDataSource;
import it.eng.spagobi.tools.datasource.dao.IDataSourceDAO;
import it.eng.spagobi.utilities.JSError;
import it.eng.spagobi.utilities.assertion.Assert;
import it.eng.spagobi.utilities.exceptions.SpagoBIException;
import it.eng.spagobi.utilities.exceptions.SpagoBIServiceException;
import it.eng.spagobi.utilities.rest.RestUtilities;
import org.apache.commons.io.IOUtils;
import org.apache.commons.jxpath.JXPathContext;
import org.apache.commons.jxpath.Pointer;
import org.apache.log4j.Logger;
import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.ECrossReferenceAdapter;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.Response;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.Map.Entry;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@ManageAuthorization
@Path("/1.0/metaWeb")
public class MetaService extends AbstractSpagoBIResource {
    private static Logger logger = Logger.getLogger(MetaService.class);
    private static final String DEFAULT_MODEL_NAME = "modelName";
    private static final Pattern PATCH_PROPERTY_NAME = Pattern.compile("[\\p{L}_][\\p{L}\\p{M}\\p{N}_.-]*");
    private static final Pattern PATCH_PATH = Pattern.compile("(?:/(?:"
            + PATCH_PROPERTY_NAME.pattern() + "|[0-9]+))++");
    private static final Pattern PATCH_INDEX = Pattern.compile("/([0-9]+)(?=/|$)");
    public static final String EMF_MODEL = "EMF_MODEL";
    public static final String EMF_MODEL_CROSS_REFERENCE = "EMF_MODEL_CROSS_REFERENCE";
    public static final String KNOWAGE_MODEL_URI = "it.eng.knowage";

    /**
     * Gets a json like this {datasourceId: 'xxx', physicalModels: ['name1', 'name2', ...], businessModels: ['name1', 'name2', ...]}
     *
     * @param dsId
     * @return
     */

    @POST
    @Path("/create")
    public Response createModels(@Context HttpServletRequest req) {
        try {
            JSONObject json = RestUtilities.readBodyAsJSONObject(req);

            IEngUserProfile profile = (IEngUserProfile) req.getSession().getAttribute(IEngUserProfile.ENG_USER_PROFILE);
            if (profile != null) {
                UserProfile userProfile = (UserProfile) profile;
                TenantManager.setTenant(new Tenant(userProfile.getOrganization()));
            }

            Model model = createEmptyModel(json);
            req.getSession().setAttribute(EMF_MODEL, model);

            JSONObject translatedModel = createJson(model);

            return Response.ok(translatedModel.toString()).build();

        } catch (IOException | JSONException e) {
            logger.error(e);
        }
        return Response.serverError().build();
    }

    @GET
    @Path("/model")
    public Response loadModelFromSession(@Context HttpServletRequest req) {
        try {
            String translatedModel = (String) req.getSession().getAttribute("translatedModel");
            return Response.ok(translatedModel).build();
        } catch (Exception e) {
            logger.error("Cannot recover model from session", e);
        }
        return Response.serverError().build();
    }

    @GET
    @Path("/loadSbiModel/{bmId}")
    public Response loadSbiModel(@PathParam("bmId") Integer bmId, @Context HttpServletRequest req) {

        try {
            IMetaModelsDAO businessModelsDAO = DAOFactory.getMetaModelsDAO();
            businessModelsDAO
                    .setUserProfile((IEngUserProfile) req.getSession().getAttribute(IEngUserProfile.ENG_USER_PROFILE));

            EmfXmiSerializer serializer = new EmfXmiSerializer();
            Content lastFileModelContent = businessModelsDAO.lastFileModelMeta(bmId);
            InputStream is = new ByteArrayInputStream(lastFileModelContent.getFileModel());
            Model model = serializer.deserialize(is);

            // Create ResourceSet and add CrossReferenceAdapter
            ResourceSet resourceSet = new ResourceSetImpl();
            URI uri = URI.createURI(KNOWAGE_MODEL_URI + model.getName());
            Resource resource = resourceSet.createResource(uri);
            resource.getContents().add(model);
            ECrossReferenceAdapter crossReferenceAdapter = new ECrossReferenceAdapter();
            resource.getResourceSet().eAdapters().add(crossReferenceAdapter);
            req.getSession().setAttribute(EMF_MODEL_CROSS_REFERENCE, crossReferenceAdapter);

            req.getSession().setAttribute(EMF_MODEL, model);

            JSONObject translatedModel = createJson(model);

            return Response.ok(translatedModel.toString()).build();

        } catch (Throwable t) {
            logger.error("Impossibile to load the model", t);
            throw new SpagoBIServiceException(req.getPathInfo(), t);
        }
    }

    @POST
    @Path("/checkRelationships")
    public Response checkRelationships(@Context HttpServletRequest req) {
        try {
            EmfXmiSerializer serializer = new EmfXmiSerializer();
            JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
            Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
            setProfileDialectThreadLocal(model);
            JSONObject oldJsonModel = createJson(model);
            applyDiff(jsonRoot, model);

            BusinessModel businessModel = model.getBusinessModels().get(0);

            BusinessModelInitializer businessModelInitializer = new BusinessModelInitializer();
            List<Pair<BusinessRelationship, Integer>> incorrectRelationships = businessModelInitializer
                    .checkRelationshipsConstraints(businessModel);

            JSONObject checksResult = new JSONObject();
            JSONArray checksArray = new JSONArray();
            for (Pair<BusinessRelationship, Integer> incorrectRelationshipPair : incorrectRelationships) {
                // extract information and convert to json
                String businessRelationshipName = incorrectRelationshipPair.a.getName();
                Integer requiredNumberOfColumns = incorrectRelationshipPair.b;
                String sourceTableName = incorrectRelationshipPair.a.getSourceTable().getName();
                String destinationTableName = incorrectRelationshipPair.a.getDestinationTable().getName();
                JSONObject incorrectRelationship = new JSONObject();
                incorrectRelationship.put("businessRelationshipName", businessRelationshipName);
                incorrectRelationship.put("sourceTableName", sourceTableName);
                incorrectRelationship.put("destinationTableName", destinationTableName);
                incorrectRelationship.put("requiredNumberOfColumns", requiredNumberOfColumns);
                checksArray.put(incorrectRelationship);
            }
            checksResult.put("incorrectRelationships", checksArray);
            JSONObject jsonModel = createJson(model);

            checksResult.put("patch", getPatch(oldJsonModel, jsonModel));
            return Response.ok(checksResult.toString()).build();

        } catch (IOException | JSONException e) {
            logger.error("Error during check of relationships", e);
        } catch (SpagoBIException e) {
            logger.error("Error during check of relationships", e);
            throw new SpagoBIServiceException(req.getPathInfo(), e);
        }
        return Response.serverError().build();

    }

    private void addCrossReferenceAdapterToResource(Model model, ECrossReferenceAdapter crossReferenceAdapter) {
        ResourceSet resourceSet = new ResourceSetImpl();
        URI uri = URI.createURI(MetaService.KNOWAGE_MODEL_URI);
        Resource resource = resourceSet.createResource(uri);
        resource.getContents().add(model);

        resource.getResourceSet().eAdapters().add(crossReferenceAdapter);
    }

    @POST
    @Path("/generateModel")
    public Response generateModel(@Context HttpServletRequest req) {
        try {
            EmfXmiSerializer serializer = new EmfXmiSerializer();
            JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
            Model model = (Model) req.getSession().getAttribute(EMF_MODEL);

            Assert.assertTrue(jsonRoot.has("data"), "data model is mandatory");
            JSONObject jsonData = jsonRoot.getJSONObject("data");
            String modelName = jsonData.getString("name");
            Integer modelId = jsonData.getInt("id");

            applyDiff(jsonRoot, model);
            ByteArrayOutputStream filee = new ByteArrayOutputStream();
            serializer.serialize(model, filee);

            IMetaModelsDAO businessModelsDAO = DAOFactory.getMetaModelsDAO();
            businessModelsDAO
                    .setUserProfile((IEngUserProfile) req.getSession().getAttribute(IEngUserProfile.ENG_USER_PROFILE));
            Content content = new Content();
            byte[] bytes = filee.toByteArray();
            content.setFileName(modelName + ".sbimodel");
            content.setFileModel(bytes);
            content.setCreationDate(new Date());
            UserProfile profile = (UserProfile) req.getSession().getAttribute(IEngUserProfile.ENG_USER_PROFILE);
            TenantManager.setTenant(new Tenant(profile.getOrganization()));
            content.setCreationUser(profile.getUserId().toString());
            Content metaModelContent = businessModelsDAO.loadActiveMetaModelContentByName(modelName);
            if (metaModelContent == null || metaModelContent.getFileModel() == null
                    || (metaModelContent.getFileModel() != null && metaModelContent.getContent() != null)) {
                businessModelsDAO.insertMetaModelContent(modelId, content);
            } else {
                businessModelsDAO.modifyMetaModelContent(modelId, content, metaModelContent.getId());
            }

            return Response.ok().build();
        } catch (IOException | JSONException e) {
            logger.error(e);
        } catch (SpagoBIException e) {
            throw new SpagoBIServiceException(req.getPathInfo(), e);
        }
        return Response.serverError().build();
    }

    @POST
    @Path("/addBusinessClass")
    public Response addBusinessClass(@Context HttpServletRequest req) {
        try {
            JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);

            Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
            setProfileDialectThreadLocal(model);
            JSONObject oldJsonModel = createJson(model);

            applyDiff(jsonRoot, model);

            JSONObject json = jsonRoot.getJSONObject("data");
            ObjectMapper mapper = new ObjectMapper();
            JsonNode newBM = mapper.readTree(json.toString());
            applyBusinessClass(newBM, model);

            JSONObject jsonModel = createJson(model);
            JsonNode patch = JsonDiff.asJson(mapper.readTree(oldJsonModel.toString()),
                    mapper.readTree(jsonModel.toString()));

            return Response.ok(patch.toString()).build();
        } catch (IOException | JSONException e) {
            logger.error(e);
        } catch (SpagoBIException e) {
            throw new SpagoBIServiceException(req.getPathInfo(), e);
        }
        return Response.serverError().build();
    }

    @POST
    @Path("moveBusinessClass")
    public String moveBusinessClass(@Context HttpServletRequest req)
            throws IOException, JSONException, SpagoBIException {
        JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
        Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
        setProfileDialectThreadLocal(model);
        JSONObject oldJsonModel = createJson(model);

        applyDiff(jsonRoot, model);

        JSONObject json = jsonRoot.getJSONObject("data");
        Integer index = json.getInt("index");
        Integer direction = json.getInt("direction");

        moveBusinessClass(model, index, direction);
        JSONObject jsonModel = createJson(model);

        return getPatch(oldJsonModel, jsonModel);
    }

    /**
     * @param model
     * @param index
     * @param direction
     */
    private void moveBusinessClass(Model model, Integer index, Integer direction) {

        List<BusinessColumnSet> businessClasses = model.getBusinessModels().get(0).getTables();
        BusinessColumnSet businessClass = businessClasses.get(index);
        businessClasses.remove(businessClass);
        businessClasses.add(index + direction, businessClass);

    }

    @POST
    @Path("/addBusinessRelation")
    public Response addBusinessRelation(@Context HttpServletRequest req) {
        try {
            JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);

            Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
            setProfileDialectThreadLocal(model);
            JSONObject oldJsonModel = createJson(model);

            applyDiff(jsonRoot, model);

            JSONObject json = jsonRoot.getJSONObject("data");

            // Setting uniqueName equals to name because front-end sends only a "name" field
            String name = json.getString("name");
            json.put("uniqueName", name);

            BusinessModel bm = model.getBusinessModels().get(0);

            ObjectMapper mapper = new ObjectMapper();
            JsonNode rel = mapper.readTree(json.toString());
            applyRelationships(rel, bm);

            JSONObject jsonModel = createJson(model);
            JsonNode patch = JsonDiff.asJson(mapper.readTree(oldJsonModel.toString()),
                    mapper.readTree(jsonModel.toString()));

            return Response.ok(patch.toString()).build();
        } catch (IOException | JSONException e) {
            logger.error(e);
        } catch (SpagoBIException e) {
            throw new SpagoBIServiceException(req.getPathInfo(), e);
        }
        return Response.serverError().build();
    }

    /*
     * Just apply the patch without adding new data
     */
    @POST
    @Path("/updateModel")
    public Response updateModel(@Context HttpServletRequest req) {
        try {
            JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
            Model model = (Model) req.getSession().getAttribute(EMF_MODEL);

            setProfileDialectThreadLocal(model);

            JSONObject oldJsonModel = createJson(model);
            applyDiff(jsonRoot, model);
            JSONObject jsonModel = createJson(model);
            ObjectMapper mapper = new ObjectMapper();
            JsonNode patch = JsonDiff.asJson(mapper.readTree(oldJsonModel.toString()),
                    mapper.readTree(jsonModel.toString()));

            return Response.ok(patch.toString()).build();
        } catch (IOException | JSONException e) {
            logger.error(e);
        } catch (SpagoBIException e) {
            throw new SpagoBIServiceException(req.getPathInfo(), e);
        } catch (Exception e) {
            throw new SpagoBIServiceException(req.getPathInfo(), e);
        } finally {
            DbTypeThreadLocal.unset();
        }
        return Response.serverError().build();
    }

    @POST
    @Path("/addBusinessView")
    public Response addBusinessView(@Context HttpServletRequest req) {
        try {
            JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
            Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
            setProfileDialectThreadLocal(model);
            JSONObject oldJsonModel = createJson(model);

            applyDiff(jsonRoot, model);

            JSONObject json = jsonRoot.getJSONObject("data");

            JSONObject relationships = json.getJSONObject("relationships");

            BusinessModelInitializer businessModelInitializer = new BusinessModelInitializer();
            BusinessModel bm = model.getBusinessModels().get(0);
            PhysicalModel physicalModel = model.getPhysicalModels().get(0);

            BusinessView bw = null;
            if (json.has("viewUniqueName")) {
                bw = bm.getBusinessViewByUniqueName(json.getString("viewUniqueName"));
                // Clearing old join relationships
                bw.getJoinRelationships().clear();
            } else {
                bw = BusinessModelFactory.eINSTANCE.createBusinessView();
                bw.setName(json.getString("name"));
                bm.addBusinessView(bw);
                bw.setDescription(json.optString("description"));

                // BusinessTable sourceBusinessClass = bm.getBusinessTableByUniqueName(json.getString("sourceBusinessClass"));

                // Adding source table only if it has not been selected
                JSONArray physicaltables = json.getJSONArray("physicaltable");
                // boolean addSourceTable = true;
                for (int i = 0; i < physicaltables.length(); i++) {
                    String ptName = physicaltables.getString(i);
                    // if (ptName.equals(sourceBusinessClass.getPhysicalTable().getName())) {
                    // addSourceTable = false;
                    // }
                    PhysicalTable pt = physicalModel.getTable(ptName);
                    bw.getPhysicalTables().add(pt);

                    EList<PhysicalColumn> ptcol = pt.getColumns();
                    for (int pci = 0; pci < ptcol.size(); pci++) {
                        businessModelInitializer.addColumn(ptcol.get(pci), bw);
                    }
                }
                // if (addSourceTable) {
                // physicaltables.put(sourceBusinessClass.getPhysicalTable().getName());
                // }

                // Copy relationships
                // Iterator<BusinessRelationship> sourceRelIterator = sourceBusinessClass.getRelationships().iterator();
                // BusinessModelFactory.eINSTANCE.createBusinessRelationship();
                // while (sourceRelIterator.hasNext()) {
                // BusinessRelationship sourceRel = sourceRelIterator.next();
                // String relationshipName = sourceRel.getName();
                // BusinessColumnSet source = null;
                // if (sourceRel.getSourceTable().getUniqueName().equals(sourceBusinessClass.getUniqueName())) {
                // source = bw;
                // } else {
                // source = sourceRel.getSourceTable();
                // }
                // BusinessColumnSet destination = null;
                // if (sourceRel.getDestinationTable().getUniqueName().equals(sourceBusinessClass.getUniqueName())) {
                // destination = bw;
                // } else {
                // destination = sourceRel.getDestinationTable();
                // }
                // ModelPropertyType cardinalityType = sourceRel.getPropertyType(BusinessModelPropertiesFromFileInitializer.RELATIONSHIP_CARDINALITY);
                // String cardinality = sourceRel.getProperties().get(cardinalityType.getId()).getValue();
                // List<BusinessColumn> destinationCol = sourceRel.getDestinationColumns();
                // List<BusinessColumn> sourceCol = sourceRel.getSourceColumns();
                // businessModelInitializer.addRelationship(new BusinessRelationshipDescriptor(source, destination, sourceCol, destinationCol, cardinality,
                // relationshipName));
                // }
                //
                // // Add identifiers
                // BusinessIdentifier identifier = sourceBusinessClass.getIdentifier();
                // businessModelInitializer.addIdentifier(identifier.getName(), bw, identifier.getColumns());

            }
            List<BusinessViewInnerJoinRelationshipDescriptor> innerJoinRelationshipDescriptors = new ArrayList<>();

            // Calculating join relationships to add to BusinessView
            Iterator<String> relationshipsIterator = relationships.keys();
            while (relationshipsIterator.hasNext()) {
                String tableName = relationshipsIterator.next();
                PhysicalTable destinationTable = physicalModel.getTable(tableName);

                JSONObject destinationColumns = relationships.getJSONObject(tableName);
                Iterator<String> destinationColumnsIterator = destinationColumns.keys();
                while (destinationColumnsIterator.hasNext()) {
                    String destinationColumnName = destinationColumnsIterator.next();
                    PhysicalColumn destinationColumn = destinationTable.getColumn(destinationColumnName);

                    JSONObject sourceTables = destinationColumns.getJSONObject(destinationColumnName);
                    Iterator<String> sourceTablesIterator = sourceTables.keys();
                    while (sourceTablesIterator.hasNext()) {
                        String sourceTableName = sourceTablesIterator.next();
                        PhysicalTable sourceTable = physicalModel.getTable(sourceTableName);

                        BusinessViewInnerJoinRelationshipDescriptor innerJoinRelationshipDescriptor = new BusinessViewInnerJoinRelationshipDescriptor(
                                sourceTable, destinationTable);
                        int index = innerJoinRelationshipDescriptors.indexOf(innerJoinRelationshipDescriptor);
                        if (index < 0) {
                            innerJoinRelationshipDescriptors.add(innerJoinRelationshipDescriptor);
                        } else {
                            innerJoinRelationshipDescriptor = innerJoinRelationshipDescriptors.get(index);
                        }
                        innerJoinRelationshipDescriptor.getDestinationColumns().add(destinationColumn);

                        JSONArray sourceColumns = sourceTables.getJSONArray(sourceTableName);
                        for (int x = 0; x < sourceColumns.length(); x++) {
                            String sourceColName = sourceColumns.getString(x);
                            PhysicalColumn sourceCol = sourceTable.getColumn(sourceColName);

                            innerJoinRelationshipDescriptor.getSourceColumns().add(sourceCol);
                        }
                    }
                }
            }

            // Adding join relationships to BusinessView
            for (BusinessViewInnerJoinRelationshipDescriptor businessViewInnerJoinRelationshipDescriptor : innerJoinRelationshipDescriptors) {
                BusinessViewInnerJoinRelationship innerJoinRelationship = businessModelInitializer
                        .addBusinessViewInnerJoinRelationship(bm, businessViewInnerJoinRelationshipDescriptor);
                bw.getJoinRelationships().add(innerJoinRelationship);
            }

            JSONObject jsonModel = createJson(model);
            ObjectMapper mapper = new ObjectMapper();
            JsonNode patch = JsonDiff.asJson(mapper.readTree(oldJsonModel.toString()),
                    mapper.readTree(jsonModel.toString()));

            return Response.ok(patch.toString()).build();
        } catch (IOException | JSONException e) {
            logger.error(e);
            throw new SpagoBIServiceException(req.getPathInfo(), e);
        } catch (SpagoBIException e) {
            logger.error(e);
            throw new SpagoBIServiceException(req.getPathInfo(), e);
        }
    }

    @POST
    @Path("/addPhysicalColumnToBusinessView")
    public Response addPhysicalColumnToBusinessView(@Context HttpServletRequest req) {
        try {
            JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
            Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
            JSONObject oldJsonModel = createJson(model);

            applyDiff(jsonRoot, model);

            JSONObject json = jsonRoot.getJSONObject("data");

            BusinessModelInitializer businessModelInitializer = new BusinessModelInitializer();
            BusinessModel bm = model.getBusinessModels().get(0);
            PhysicalModel physicalModel = model.getPhysicalModels().get(0);

            BusinessView bw = bm.getBusinessViewByUniqueName(json.getString("viewUniqueName"));

            JSONArray physicaltables = json.getJSONArray("physicalTables");
            for (int i = 0; i < physicaltables.length(); i++) {
                String ptName = physicaltables.getString(i);
                PhysicalTable pt = physicalModel.getTable(ptName);
                bw.getPhysicalTables().add(pt);

                EList<PhysicalColumn> ptcol = pt.getColumns();
                for (int pci = 0; pci < ptcol.size(); pci++) {
                    businessModelInitializer.addColumn(ptcol.get(pci), bw);
                }
            }

            JSONObject jsonModel = createJson(model);
            ObjectMapper mapper = new ObjectMapper();
            JsonNode patch = JsonDiff.asJson(mapper.readTree(oldJsonModel.toString()),
                    mapper.readTree(jsonModel.toString()));

            return Response.ok(patch.toString()).build();
        } catch (IOException | JSONException e) {
            logger.error(e);
            throw new SpagoBIServiceException(req.getPathInfo(), e);
        } catch (SpagoBIException e) {
            logger.error(e);
            throw new SpagoBIServiceException(req.getPathInfo(), e);
        }
    }

    @POST
    @Path("/deletePhysicalColumnfromBusinessView")
    public Response deletePhysicalColumnfromBusinessView(@Context HttpServletRequest req) {
        try {
            JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
            Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
            JSONObject oldJsonModel = createJson(model);

            applyDiff(jsonRoot, model);

            JSONObject json = jsonRoot.getJSONObject("data");

            BusinessModel bm = model.getBusinessModels().get(0);
            PhysicalModel physicalModel = model.getPhysicalModels().get(0);

            BusinessView bw = bm.getBusinessViewByUniqueName(json.getString("viewUniqueName"));

            PhysicalTable pt = physicalModel.getTable(json.getString("physicalTable"));
            // bw.getPhysicalTables().remove(pt);

            Iterator<BusinessColumn> colsIterator = bw.getColumns().iterator();
            while (colsIterator.hasNext()) {
                BusinessColumn businessColumn = colsIterator.next();
                if (pt.getColumn(businessColumn.getUniqueName()) != null) {
                    colsIterator.remove();
                }
            }
            /*
             * EList<PhysicalColumn> ptcol = pt.getColumns(); for (int pci = 0; pci < ptcol.size(); pci++) { bw.getColumns().remove(ptcol.get(pci)); }
             */

            JSONObject jsonModel = createJson(model);
            ObjectMapper mapper = new ObjectMapper();
            JsonNode patch = JsonDiff.asJson(mapper.readTree(oldJsonModel.toString()),
                    mapper.readTree(jsonModel.toString()));

            return Response.ok(patch.toString()).build();
        } catch (IOException | JSONException e) {
            logger.error(e);
            throw new SpagoBIServiceException(req.getPathInfo(), e);
        } catch (SpagoBIException e) {
            logger.error(e);
            throw new SpagoBIServiceException(req.getPathInfo(), e);
        }
    }

    @GET
    @Path("/modelInfos/{modelid}")
    public Response getModelInformations(@PathParam("modelid") Integer modelid, @Context HttpServletRequest req) {
        IMetaModelsDAO dao = DAOFactory.getMetaModelsDAO();
        dao.setUserProfile((IEngUserProfile) req.getSession().getAttribute(IEngUserProfile.ENG_USER_PROFILE));

        MetaModel metaModel = dao.loadMetaModelById(modelid);
        Model model = getModelWeb(metaModel.getName(), req);

        PhysicalModel physicalModel = model.getPhysicalModels().get(0);
        String schemaName = physicalModel.getSchema();
        String catalogName = physicalModel.getCatalog();

        JSONObject jsonData = new JSONObject();
        try {
            jsonData.put("schemaName", schemaName);
            jsonData.put("catalogName", catalogName);

        } catch (JSONException e) {
            logger.error(e);
            throw new SpagoBIServiceException(req.getPathInfo(), e);
        }
        return Response.ok(jsonData.toString()).build();

    }

    @GET
    @Path("/buildModel/{modelid}")
    public Response buildModel(@PathParam("modelid") Integer modelid, @Context HttpServletRequest req) {
        IMetaModelsDAO dao = DAOFactory.getMetaModelsDAO();
        dao.setUserProfile((IEngUserProfile) req.getSession().getAttribute(IEngUserProfile.ENG_USER_PROFILE));
        logger.debug("Loading metamodel...");

        JSError errors = null;
        try {
            MetaModel metaModel = dao.loadMetaModelById(modelid);
            logger.debug("Loading Model entity of metamodel...");

            Model model = getModelWeb(metaModel.getName(), req);
            // meta model version (content)
            String modelName = req.getParameter("model");
            String schemaName = req.getParameter("schema");
            String catalogName = req.getParameter("catalog");
            String isForRegistry = req.getParameter("registry");
            String includeSourcesValue = req.getParameter("includeSources");

            setProfileDialectThreadLocal(model);

            logger.debug("Loading Business Model entity of metamodel...");
            BusinessModel businessModel = model.getBusinessModels().get(0);

            logger.debug("setting model name [" + modelName + "]");
            // set specified model name
            setModelName(businessModel, modelName);

            logger.debug("setting schema name [" + schemaName + "]");
            // set specified schema name for generation
            setSchemaName(businessModel, schemaName);

            logger.debug("setting catalog name [" + catalogName + "]");
            // set specified catalog name for generation
            setCatalogName(businessModel, catalogName);

            boolean isUpdatable = Boolean.parseBoolean(isForRegistry);
            // include sources or not with the generated datamart
            boolean includeSources = Boolean.parseBoolean(includeSourcesValue);

            logger.debug("Getting Jar Generator...");

            JpaMappingJarGenerator jpaMappingJarGenerator = new JpaMappingJarGenerator();

            logger.debug("Base Library directory: " + req.getServletContext().getRealPath(File.separator));

            String libDir = req.getServletContext().getRealPath("") + File.separator + "WEB-INF" + File.separator
                    + "lib" + File.separator;
            logger.debug("Library directory: " + libDir);

            String filename = metaModel.getName() + ".jar";
            logger.debug("Jar file name that will be generated: " + filename);
            jpaMappingJarGenerator.setJarFileName(filename);
            ByteArrayOutputStream errorLog = new ByteArrayOutputStream();
            logger.debug("Setting error log");
            jpaMappingJarGenerator.setErrorLog(new PrintWriter(errorLog));
            Content content = dao.lastFileModelMeta(modelid);
            errors = new JSError();
            try {
                java.nio.file.Path outDir = Files.createTempDirectory("model_");
                logger.debug("Output directory: " + outDir);

                try {
                    jpaMappingJarGenerator.generate(businessModel, outDir.toString(), isUpdatable, includeSources,
                            new File(libDir), content.getFileModel());
                } catch (GenerationException e) {
                    logger.error("Error while generating JPA jar file", e);
                    errors.addErrorKey("metaWeb.generation.generic.error");
                }
                logger.debug("Setting generic info on content");
                dao.setUserProfile((IEngUserProfile) req.getSession().getAttribute(IEngUserProfile.ENG_USER_PROFILE));
                content.setCreationDate(new Date());
                content.setCreationUser(getUserProfile().getUserName().toString());
                if (!errors.hasErrors()) {
                    logger.debug("Datamart compilation of model classes is OK");
                    String tmpDirJarFile = outDir + File.separator + model.getBusinessModels().get(0).getName()
                            + File.separator + "dist";
                    logger.debug("Temporary directory jar file: " + tmpDirJarFile);
                    InputStream inputStream = new FileInputStream(tmpDirJarFile + File.separator + filename);
                    byte[] bytes = IOUtils.toByteArray(inputStream);

                    content.setContent(bytes);
                    content.setFileName(filename);

                    dao.modifyMetaModelContent(modelid, content, content.getId());
                } else if (errorLog.size() > 0) {
                    logger.debug("Datamart generation has errors");
                    content.setContent(errorLog.toByteArray());
                    content.setFileName(metaModel.getName() + ".log");
                    dao.modifyMetaModelContent(modelid, content, content.getId());
                    errors.addErrorKey("metaWeb.generation.error.log");
                }

            } catch (IOException e) {
                logger.error("Error during metamodel generation - IOException", e);
                errors.addErrorKey("metaWeb.generation.io.error", e.getMessage());
            } catch (AssertionError e) {
                logger.error("Error during metamodel generation - AssertionError", e);
                errors.addError(e.getMessage());
            } catch (Throwable t) {
                logger.error("Error during metamodel generation", t);
                errors.addErrorKey("common.generic.error");
            }
        } finally {
            DbTypeThreadLocal.unset();
        }
        return Response.ok(errors.toString()).build();
    }

    @POST
    @Path("/setCalculatedField")
    public Response setCalculatedBM(@Context HttpServletRequest req)
            throws IOException, JSONException, SpagoBIException {
        JsonNode patch = null;
        try {
            JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);

            Model model = (Model) req.getSession().getAttribute(EMF_MODEL);

            setProfileDialectThreadLocal(model);

            JSONObject oldJsonModel = createJson(model);

            applyDiff(jsonRoot, model);

            JSONObject jsonData = jsonRoot.getJSONObject("data");
            String name = jsonData.getString("name");
            String expression = jsonData.getString("expression");
            String dataType = jsonData.getString("dataType");
            String sourceTableName = jsonData.getString("sourceTableName");
            Boolean editMode = jsonData.getBoolean("editMode");
            String columnType = jsonData.optString("columnType");

            BusinessModel bm = model.getBusinessModels().get(0);
            BusinessColumnSet sourceBcs = bm.getBusinessTableByUniqueName(sourceTableName);
            if (sourceBcs == null) {
                // Business view
                sourceBcs = bm.getBusinessViewByUniqueName(sourceTableName);
            }
            try {
                // CalculatedFieldDescriptor cfd = new CalculatedFieldDescriptor(name, expression, dataType, sourceBcs);
                CalculatedFieldDescriptor cfd = new CalculatedFieldDescriptor();
                cfd.setName(name);
                cfd.setExpression(expression);
                cfd.setDataType(dataType);
                cfd.setBusinessColumnSet(sourceBcs);
                cfd.setColumnType(columnType);
                BusinessModelInitializer businessModelInitializer = new BusinessModelInitializer();
                if (editMode) {
                    String uniquename = jsonData.getString("uniquename");
                    businessModelInitializer.editCalculatedColumn(sourceBcs.getCalculatedBusinessColumn(uniquename),
                            cfd);
                } else {
                    businessModelInitializer.addCalculatedColumn(cfd);
                }

            } catch (KnowageMetaException t) {
                logger.error("Error during set of calculated field", t);
                return Response.ok(new JSError().addError(t.getMessage()).toString()).build();
            }

            JSONObject jsonModel = createJson(model);
            ObjectMapper mapper = new ObjectMapper();
            patch = JsonDiff.asJson(mapper.readTree(oldJsonModel.toString()), mapper.readTree(jsonModel.toString()));
        } finally {
            DbTypeThreadLocal.unset();
        }
        return Response.ok(patch.toString()).build();

    }

    @POST
    @Path("/deleteCalculatedField")
    public Response deleteCalculatedField(@Context HttpServletRequest req)
            throws IOException, JSONException, SpagoBIException {
        JsonNode patch = null;
        try {
            JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
            Model model = (Model) req.getSession().getAttribute(EMF_MODEL);

            setProfileDialectThreadLocal(model);

            JSONObject oldJsonModel = createJson(model);

            applyDiff(jsonRoot, model);

            JSONObject json = jsonRoot.getJSONObject("data");
            String name = json.getString("name");
            String sourceTableName = json.getString("sourceTableName");

            BusinessModel bm = model.getBusinessModels().get(0);
            BusinessColumnSet sourceBcs = bm.getBusinessTableByUniqueName(sourceTableName);
            if (sourceBcs == null) {
                // Business View
                sourceBcs = bm.getBusinessViewByUniqueName(sourceTableName);
            }

            List<BusinessColumn> cbcList = sourceBcs.getColumns();
            Iterator<BusinessColumn> i = cbcList.iterator();
            while (i.hasNext()) {
                BusinessColumn column = i.next();
                if (column instanceof CalculatedBusinessColumn) {
                    if (column.getName().equals(name)) {
                        i.remove();
                    }
                }
            }

            JSONObject jsonModel = createJson(model);
            ObjectMapper mapper = new ObjectMapper();

            patch = JsonDiff.asJson(mapper.readTree(oldJsonModel.toString()), mapper.readTree(jsonModel.toString()));
        } finally {
            DbTypeThreadLocal.unset();
        }

        return Response.ok(patch.toString()).build();

    }

    @POST
    @Path("/deleteBusinessClass")
    public Response deleteBusinessClass(@Context HttpServletRequest req)
            throws IOException, JSONException, SpagoBIException {

        JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
        Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
        setProfileDialectThreadLocal(model);
        JSONObject oldJsonModel = createJson(model);

        applyDiff(jsonRoot, model);

        JSONObject json = jsonRoot.getJSONObject("data");
        String bmName = json.getString("name");
        model.getBusinessModels().get(0).deleteBusinessTableByUniqueName(bmName);

        JSONObject jsonModel = createJson(model);
        ObjectMapper mapper = new ObjectMapper();
        JsonNode patch = JsonDiff.asJson(mapper.readTree(oldJsonModel.toString()),
                mapper.readTree(jsonModel.toString()));

        return Response.ok(patch.toString()).build();

    }

    @POST
    @Path("/deleteBusinessRelation")
    public String deleteBusinessRelation(@Context HttpServletRequest req)
            throws IOException, JSONException, SpagoBIException {

        JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
        Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
        JSONObject oldJsonModel = createJson(model);

        applyDiff(jsonRoot, model);

        JSONObject json = jsonRoot.getJSONObject("data");
        String relName = json.getString("name");
        String sourceTableName = json.getString("sourceTableName");
        String destinationTableName = json.getString("destinationTableName");

        BusinessModel businessModel = model.getBusinessModels().get(0);
        BusinessTable businessTable = businessModel.getBusinessTableByUniqueName(sourceTableName);
        BusinessRelationship businessRelationshipToRemove = null;
        if (businessTable != null) {
            List<BusinessRelationship> businessRelationships = businessTable.getRelationships();

            for (BusinessRelationship businessRelationship : businessRelationships) {
                String brSourceTableName = businessRelationship.getSourceTable().getUniqueName();
                String brDestinationTableName = businessRelationship.getDestinationTable().getUniqueName();
                String brName = businessRelationship.getUniqueName();
                if (brSourceTableName.equals(sourceTableName) && brDestinationTableName.equals(destinationTableName)
                        && brName.equals(relName)) {
                    // found relationship to be removed
                    businessRelationshipToRemove = businessRelationship;
                    break;
                }
            }
            if (businessRelationshipToRemove != null) {
                // remove the relationship from the model
                businessTable.getModel().getRelationships().remove(businessRelationshipToRemove);
            }
        }

        JSONObject jsonModel = createJson(model);

        return getPatch(oldJsonModel, jsonModel);

    }

    @POST
    @Path("/deleteBusinessView")
    public Response deleteBusinessView(@Context HttpServletRequest req)
            throws IOException, JSONException, SpagoBIException {
        JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
        Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
        setProfileDialectThreadLocal(model);
        JSONObject oldJsonModel = createJson(model);

        applyDiff(jsonRoot, model);

        JSONObject json = jsonRoot.getJSONObject("data");
        String bmName = json.getString("name");
        model.getBusinessModels().get(0).deleteBusinessViewByUniqueName(bmName);

        JSONObject jsonModel = createJson(model);
        ObjectMapper mapper = new ObjectMapper();
        JsonNode patch = JsonDiff.asJson(mapper.readTree(oldJsonModel.toString()),
                mapper.readTree(jsonModel.toString()));

        return Response.ok(patch.toString()).build();
    }

    @POST
    @Path("/saveBusinessDomain")
    public Response saveBusinessDomain(@Context HttpServletRequest req) {
        try {
            JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
            Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
            setProfileDialectThreadLocal(model);
            // A Business Domain update only touches /businessDomains. Avoid serializing
            // the entire model when the client has no pending changes to apply.
            boolean domainOnlyPatch = hasEmptyDiff(jsonRoot);
            JSONObject oldJsonModel = domainOnlyPatch ? createBusinessDomainsSnapshot(model) : createJson(model);

            if (!domainOnlyPatch) {
                applyDiff(jsonRoot, model);
            }

            JSONObject json = jsonRoot.getJSONObject("data");
            upsertBusinessDomain(model, json);

            JSONObject jsonModel = domainOnlyPatch ? createBusinessDomainsSnapshot(model) : createJson(model);
            return Response.ok(getPatch(oldJsonModel, jsonModel)).build();
        } catch (IOException | JSONException | SpagoBIException e) {
            throw new SpagoBIServiceException(req.getPathInfo(), e);
        }
    }

    @POST
    @Path("/deleteBusinessDomain")
    public Response deleteBusinessDomain(@Context HttpServletRequest req) {
        try {
            JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
            Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
            setProfileDialectThreadLocal(model);
            JSONObject oldJsonModel = createJson(model);

            applyDiff(jsonRoot, model);

            JSONObject json = jsonRoot.getJSONObject("data");
            deleteBusinessDomainEntry(model, json);

            JSONObject jsonModel = createJson(model);
            return Response.ok(getPatch(oldJsonModel, jsonModel)).build();
        } catch (IOException | JSONException | SpagoBIException e) {
            throw new SpagoBIServiceException(req.getPathInfo(), e);
        }
    }

    void upsertBusinessDomain(Model model, JSONObject json) throws JSONException, SpagoBIException {
        BusinessModel businessModel = model.getBusinessModels().get(0);
        String uniqueName = json.optString("uniqueName", null);
        String name = getRequiredString(json, "name");

        BusinessDomain businessDomain = findBusinessDomainForUpdate(businessModel, json);
        BusinessDomain domainWithSameName = findBusinessDomainByName(businessModel, name);
        if (domainWithSameName != null && domainWithSameName != businessDomain) {
            throw new SpagoBIException("Business domain [" + name + "] already exists");
        }

        List<BusinessColumnSet> domainTables = new ArrayList<>();
        JSONArray tables = json.getJSONArray("tables");
        if (tables.length() == 0) {
            throw new SpagoBIException("At least one business table/view is required for domain [" + name + "]");
        }
        for (int i = 0; i < tables.length(); i++) {
            String tableUniqueName = tables.getString(i);
            BusinessColumnSet table = businessModel.getTableByUniqueName(tableUniqueName);
            if (table == null) {
                throw new SpagoBIException("Cannot find business table/view [" + tableUniqueName + "] for domain [" + name + "]");
            }
            if (!domainTables.contains(table)) {
                domainTables.add(table);
            }
        }

        if (businessDomain == null) {
            businessDomain = BusinessModelFactory.eINSTANCE.createBusinessDomain();
            businessDomain.setId(UUID.randomUUID().toString());
            businessDomain.setUniqueName(buildBusinessDomainUniqueName(businessModel, uniqueName, name, null));
            businessModel.getDomains().add(businessDomain);
        } else if (isBlank(businessDomain.getUniqueName())) {
            businessDomain.setUniqueName(buildBusinessDomainUniqueName(businessModel, uniqueName, name, businessDomain));
        }

        businessDomain.setName(name);
        businessDomain.setDescription(json.optString("description", null));
        businessDomain.getTables().clear();
        businessDomain.getTables().addAll(domainTables);
    }

    void deleteBusinessDomainEntry(Model model, JSONObject json) throws JSONException, SpagoBIException {
        BusinessModel businessModel = model.getBusinessModels().get(0);
        BusinessDomain businessDomain = findBusinessDomainForUpdate(businessModel, json);
        if (businessDomain == null) {
            String name = json.optString("name", null);
            businessDomain = findBusinessDomainByName(businessModel, name);
        }
        if (businessDomain == null) {
            throw new SpagoBIException("Cannot find business domain to delete");
        }
        businessModel.getDomains().remove(businessDomain);
    }

    private BusinessDomain findBusinessDomainForUpdate(BusinessModel businessModel, JSONObject json) throws SpagoBIException {
        String uniqueName = json.optString("uniqueName", null);
        String id = json.optString("id", null);
        String originalName = json.optString("originalName", null);
        if (!isBlank(uniqueName)) {
            BusinessDomain domain = findBusinessDomain(businessModel, uniqueName);
            if (domain != null) {
                return domain;
            }
        } else if (!isBlank(id)) {
            for (BusinessDomain domain : businessModel.getDomains()) {
                if (id.equals(domain.getId())) {
                    return domain;
                }
            }
        } else if (!isBlank(originalName)) {
            BusinessDomain domain = findBusinessDomainByName(businessModel, originalName);
            if (domain != null) {
                return domain;
            }
        } else {
            return null;
        }
        throw new SpagoBIException("Cannot find business domain to update");
    }

    private BusinessDomain findBusinessDomain(BusinessModel businessModel, String uniqueName) {
        if (isBlank(uniqueName)) {
            return null;
        }
        for (BusinessDomain domain : businessModel.getDomains()) {
            if (uniqueName.equals(domain.getUniqueName())) {
                return domain;
            }
        }
        return null;
    }

    private BusinessDomain findBusinessDomainByName(BusinessModel businessModel, String name) {
        if (isBlank(name)) {
            return null;
        }
        for (BusinessDomain domain : businessModel.getDomains()) {
            if (name.equals(domain.getName())) {
                return domain;
            }
        }
        return null;
    }

    private String getRequiredString(JSONObject json, String attributeName) throws JSONException, SpagoBIException {
        String value = json.optString(attributeName, null);
        if (isBlank(value)) {
            throw new SpagoBIException("Mandatory attribute [" + attributeName + "] is missing");
        }
        return value.trim();
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private String buildBusinessDomainUniqueName(BusinessModel businessModel, String uniqueName, String fallbackName,
            BusinessDomain currentDomain) {
        String baseUniqueName = isBlank(uniqueName) ? fallbackName : uniqueName;
        baseUniqueName = baseUniqueName.replace("_", " ");
        baseUniqueName = baseUniqueName.trim().replace(" ", "_");

        String candidate = baseUniqueName;
        int index = 1;
        while (isBusinessDomainUniqueNameTaken(businessModel, candidate, currentDomain)) {
            candidate = baseUniqueName + index++;
        }
        return candidate;
    }

    private boolean isBusinessDomainUniqueNameTaken(BusinessModel businessModel, String uniqueName,
            BusinessDomain currentDomain) {
        for (BusinessDomain domain : businessModel.getDomains()) {
            if (domain != currentDomain && uniqueName.equals(domain.getUniqueName())) {
                return true;
            }
        }
        return false;
    }

    @GET
    @Path("/updatePhysicalModel")
    public Response updatePhysicalModel(@Context HttpServletRequest req) throws JSONException, EMFUserError {
        PhysicalModelInitializer physicalModelInitializer = new PhysicalModelInitializer();
        Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
        setProfileDialectThreadLocal(model);
        if (model.eAdapters().isEmpty())
            model.eAdapters().add(new ECrossReferenceAdapter());
        ECrossReferenceAdapter crossReferenceAdapter = (ECrossReferenceAdapter) model.eAdapters().get(0); // req.getSession().getAttribute(EMF_MODEL_CROSS_REFERENCE);
        physicalModelInitializer.setCrossReferenceAdapter(crossReferenceAdapter);

        String modelName = model.getName();
        IMetaModelsDAO businessModelsDAO = DAOFactory.getMetaModelsDAO();
        businessModelsDAO
                .setUserProfile((IEngUserProfile) req.getSession().getAttribute(IEngUserProfile.ENG_USER_PROFILE));
        IEngUserProfile profile = (IEngUserProfile) req.getSession().getAttribute(IEngUserProfile.ENG_USER_PROFILE);
        if (profile != null) {
            UserProfile userProfile = (UserProfile) profile;
            TenantManager.setTenant(new Tenant(userProfile.getOrganization()));
        }
        MetaModel metamodel = businessModelsDAO.loadMetaModelByName(modelName);
        String dataSourceLabel = metamodel.getDataSourceLabel();
        IDataSourceDAO dataSourceDAO = DAOFactory.getDataSourceDAO();
        IDataSource dataSource = dataSourceDAO.loadDataSourceByLabel(dataSourceLabel);
        // PhysicalModel phyMod = model.getPhysicalModels().get(0);
        // IDataSource dataSource = phyMod.getDataSource();

        List<String> missingTables = physicalModelInitializer.getMissingTablesNames(dataSource,
                model.getPhysicalModels().get(0), metamodel);
        List<String> missingColumns = physicalModelInitializer.getMissingColumnsNames(dataSource,
                model.getPhysicalModels().get(0), metamodel);
        List<String> removingItems = physicalModelInitializer.getRemovedTablesAndColumnsNames(dataSource,
                model.getPhysicalModels().get(0), metamodel);
        JSONObject resp = new JSONObject();
        resp.put("missingTables", new JSONArray(JsonConverter.objectToJson(missingTables, missingTables.getClass())));
        resp.put("missingColumns",
                new JSONArray(JsonConverter.objectToJson(missingColumns, missingColumns.getClass())));
        resp.put("removingItems", new JSONArray(JsonConverter.objectToJson(removingItems, removingItems.getClass())));
        return Response.ok(resp.toString()).build();
    }

    @POST
    @Path("/updatePhysicalModel")
    @SuppressWarnings("unchecked")
    public Response applyUpdatePhysicalModel(@Context HttpServletRequest req)
            throws JSONException, IOException, EMFUserError {
        Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
        setProfileDialectThreadLocal(model);
        JSONObject oldJsonModel = createJson(model);

        String modelName = model.getName();
        IMetaModelsDAO businessModelsDAO = DAOFactory.getMetaModelsDAO();
        businessModelsDAO
                .setUserProfile((IEngUserProfile) req.getSession().getAttribute(IEngUserProfile.ENG_USER_PROFILE));
        IEngUserProfile profile = (IEngUserProfile) req.getSession().getAttribute(IEngUserProfile.ENG_USER_PROFILE);
        if (profile != null) {
            UserProfile userProfile = (UserProfile) profile;
            TenantManager.setTenant(new Tenant(userProfile.getOrganization()));
        }
        MetaModel metamodel = businessModelsDAO.loadMetaModelByName(modelName);
        String dataSourceLabel = metamodel.getDataSourceLabel();
        IDataSourceDAO dataSourceDAO = DAOFactory.getDataSourceDAO();
        IDataSource dataSource = dataSourceDAO.loadDataSourceByLabel(dataSourceLabel);

        JSONObject json = RestUtilities.readBodyAsJSONObject(req);
        List<String> tables = (List<String>) JsonConverter.jsonToObject(json.getString("tables"), List.class);
        PhysicalModelInitializer physicalModelInitializer = new PhysicalModelInitializer();
        if (model.eAdapters().isEmpty())
            model.eAdapters().add(new ECrossReferenceAdapter());
        ECrossReferenceAdapter crossReferenceAdapter = (ECrossReferenceAdapter) model.eAdapters().get(0); // req.getSession().getAttribute(EMF_MODEL_CROSS_REFERENCE);
        physicalModelInitializer.setCrossReferenceAdapter(crossReferenceAdapter);
        physicalModelInitializer.setRootModel(model);
        PhysicalModel originalPM = model.getPhysicalModels().get(0);
        List<String> currTables = new ArrayList<>();
        for (PhysicalTable pt : originalPM.getTables()) {
            currTables.add(pt.getName());
        }
        currTables.addAll(tables);

        PhysicalModel phyMod = physicalModelInitializer.initializeLigth(originalPM, currTables, dataSource);
        physicalModelInitializer.updateModel(originalPM, phyMod, tables);

        JSONObject jsonModel = createJson(model);
        ObjectMapper mapper = new ObjectMapper();
        JsonNode patch = JsonDiff.asJson(mapper.readTree(oldJsonModel.toString()),
                mapper.readTree(jsonModel.toString()));

        return Response.ok(patch.toString()).build();
    }

    @POST
    @Path("/createBusinessColumn")
    public Response createBusinessColumn(@Context HttpServletRequest req)
            throws SpagoBIException, IOException, JSONException {
        JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
        Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
        setProfileDialectThreadLocal(model);
        JSONObject oldJsonModel = createJson(model);

        applyDiff(jsonRoot, model);

        JSONObject json = jsonRoot.getJSONObject("data");
        JSONArray columns = json.getJSONArray("columns");
        for (int i = 0; i < columns.length(); i++) {
            addColumn(model, columns.getJSONObject(i));
        }

        JSONObject jsonModel = createJson(model);

        return Response.ok(getPatch(oldJsonModel, jsonModel)).build();
    }

    /**
     * @param model
     * @param json
     * @throws JSONException
     */
    private void addColumn(Model model, JSONObject json) throws JSONException {
        String physicalTableName = json.getString("physicalTableName");
        String physicalColumnName = json.getString("physicalColumnName");
        String businessModelUniqueName = json.getString("businessModelUniqueName");
        PhysicalColumn physicalColumn = model.getPhysicalModels().get(0).getTable(physicalTableName)
                .getColumn(physicalColumnName);
        BusinessColumnSet currBM = model.getBusinessModels().get(0).getTableByUniqueName(businessModelUniqueName);
        BusinessModelInitializer businessModelInitializer = new BusinessModelInitializer();
        businessModelInitializer.addColumn(physicalColumn, currBM);
    }

    /**
     * Compute the patch without creating full-size intermediate JSON strings.
     * This is shared by multiple Metaweb operations, not just Business Domains.
     */
    private String getPatch(JSONObject oldJsonModel, JSONObject jsonModel) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        JsonNode patch = JsonDiff.asJson(toJacksonNode(oldJsonModel, mapper),
                toJacksonNode(jsonModel, mapper));
        return patch.toString();
    }

    // Keep the JSON value types and structure produced by JSONObject.toString()
    // while avoiding the expensive String -> Jackson tree round-trip.
    static JsonNode toJacksonNode(Object value, ObjectMapper mapper) {
        if (value == null || value == JSONObject.NULL) {
            return NullNode.getInstance();
        }
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            ObjectNode result = mapper.createObjectNode();
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                result.set(key, toJacksonNode(object.opt(key), mapper));
            }
            return result;
        }
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            ArrayNode result = mapper.createArrayNode();
            for (int i = 0; i < array.length(); i++) {
                result.add(toJacksonNode(array.opt(i), mapper));
            }
            return result;
        }
        return mapper.valueToTree(value);
    }

    // Only skip the full model snapshot when no other frontend changes are pending.
    // Unknown diff formats are deliberately handled by the legacy path.
    private static boolean hasEmptyDiff(JSONObject jsonRoot) {
        if (!jsonRoot.has("diff") || jsonRoot.isNull("diff")) {
            return true;
        }
        Object diff = jsonRoot.opt("diff");
        if (diff instanceof JSONArray) {
            return ((JSONArray) diff).length() == 0;
        }
        if (diff instanceof String) {
            String value = ((String) diff).trim();
            return value.isEmpty() || "[]".equals(value);
        }
        return false;
    }

    private static JSONObject createBusinessDomainsSnapshot(Model model) throws JSONException {
        BusinessModel businessModel = model.getBusinessModels().get(0);
        return new JSONObject().put("businessDomains", createBusinessDomainsJson(businessModel));
    }

    @POST
    @Path("/moveBusinessColumn")
    public String moveBusinessColumn(@Context HttpServletRequest req)
            throws SpagoBIException, IOException, JSONException {
        JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
        Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
        setProfileDialectThreadLocal(model);
        JSONObject oldJsonModel = createJson(model);

        applyDiff(jsonRoot, model);

        JSONObject json = jsonRoot.getJSONObject("data");
        String businessModelUniqueName = json.getString("businessModelUniqueName");
        Integer index = json.getInt("index");
        Integer direction = json.getInt("direction");

        moveColumn(model, businessModelUniqueName, index, direction);
        JSONObject jsonModel = createJson(model);

        return getPatch(oldJsonModel, jsonModel);
    }

    /**
     * @param model
     * @param businessModelUniqueName
     * @param index
     * @param direction
     */
    private void moveColumn(Model model, String businessModelUniqueName, Integer index, Integer direction) {
        BusinessColumnSet currBM = model.getBusinessModels().get(0).getTableByUniqueName(businessModelUniqueName);
        List<BusinessColumn> columns = currBM.getColumns();
        BusinessColumn movingColumn = columns.get(index);
        columns.remove(movingColumn);
        columns.add(index + direction, movingColumn);
    }

    @POST
    @Path("/deleteBusinessColumn")
    public Response deleteBusinessColumn(@Context HttpServletRequest req)
            throws SpagoBIException, IOException, JSONException {
        JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
        Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
        setProfileDialectThreadLocal(model);
        JSONObject oldJsonModel = createJson(model);

        applyDiff(jsonRoot, model);

        JSONObject json = jsonRoot.getJSONObject("data");
        String businessColumnUniqueName = json.getString("businessColumnUniqueName");
        String businessModelUniqueName = json.getString("businessModelUniqueName");
        BusinessColumnSet currBM = model.getBusinessModels().get(0).getTableByUniqueName(businessModelUniqueName);
        SimpleBusinessColumn columnToDelete = currBM.getSimpleBusinessColumnByUniqueName(businessColumnUniqueName);
        if (columnToDelete == null || columnToDelete.isIdentifier() || columnToDelete.isPartOfCompositeIdentifier()) {
            // cannot delete because is an identifier
            JSONObject jsonObject = new JSONObject();
            JSONArray jsonArray = new JSONArray();
            JSONObject jsonObjectMessage = new JSONObject();
            jsonObjectMessage.put("message",
                    "Cannot delete column used as identifier, please unset it as identifier first");
            jsonArray.put(jsonObjectMessage);
            jsonObject.put("errors", jsonArray);
            return Response.status(Response.Status.BAD_REQUEST).entity(jsonObject.toString()).build();

        }
        // check if columns is used in a business relationship, if yes the delete is not possible
        List<BusinessRelationship> businessRelationships = currBM.getRelationships();
        boolean canDelete = true;
        for (BusinessRelationship businessRelationship : businessRelationships) {
            List<SimpleBusinessColumn> sourceColumns = businessRelationship.getSourceSimpleBusinessColumns();
            if (sourceColumns.contains(columnToDelete)) {
                canDelete = false;
                break;
            }
            List<SimpleBusinessColumn> destinationColumns = businessRelationship.getDestinationSimpleBusinessColumns();
            if (destinationColumns.contains(columnToDelete)) {
                canDelete = false;
                break;
            }

        }
        if (!canDelete) {
            // cannot delete column is inside a business relationship
            JSONObject jsonObject = new JSONObject();
            JSONArray jsonArray = new JSONArray();
            JSONObject jsonObjectMessage = new JSONObject();
            jsonObjectMessage.put("message",
                    "Cannot delete column used in a business relationship, please remove the relationship first");
            jsonArray.put(jsonObjectMessage);
            jsonObject.put("errors", jsonArray);
            return Response.status(Response.Status.BAD_REQUEST).entity(jsonObject.toString()).build();
        }

        columnToDelete.setIdentifier(false);
        currBM.getColumns().remove(columnToDelete);

        JSONObject jsonModel = createJson(model);
        ObjectMapper mapper = new ObjectMapper();
        JsonNode patch = JsonDiff.asJson(mapper.readTree(oldJsonModel.toString()),
                mapper.readTree(jsonModel.toString()));

        return Response.ok(patch.toString()).build();
    }

    @POST
    @Path("/alterTemporalHierarchy")
    public Response alterTemporalHierarchy(@Context HttpServletRequest req)
            throws SpagoBIException, IOException, JSONException {
        JSONObject jsonRoot = RestUtilities.readBodyAsJSONObject(req);
        Model model = (Model) req.getSession().getAttribute(EMF_MODEL);
        JSONObject oldJsonModel = createJson(model);
        applyDiff(jsonRoot, model);
        JSONObject json = jsonRoot.getJSONObject("data");

        String businessModelUniqueName = json.getString("businessModelUniqueName");
        JSONArray hierarchy = json.getJSONArray("hierarchy");

        OlapModelInitializer omInit = new OlapModelInitializer();
        if (model.getOlapModels().isEmpty()) {
            omInit.setRootModel(model);
            omInit.initialize(model.getName());
        }
        OlapModel olapModel = model.getOlapModels().get(0);

        // remove the dimension associated if present
        Iterator<Dimension> dimIter = olapModel.getDimensions().iterator();
        while (dimIter.hasNext()) {
            Dimension dim = dimIter.next();
            if (dim.getTable().getUniqueName().equals(businessModelUniqueName)) {
                dimIter.remove();
                break;
            }
        }

        // create the new dimension

        BusinessColumnSet currBM = model.getBusinessModels().get(0).getTableByUniqueName(businessModelUniqueName);
        Dimension dim = omInit.addDimension(olapModel, currBM);

        // create the hierarchy
        for (int i = 0; i < hierarchy.length(); i++) {
            JSONObject obj = hierarchy.getJSONObject(i);
            HierarchyDescriptor hierarchyDescriptor = new HierarchyDescriptor();
            hierarchyDescriptor.setName(obj.getString("name"));
            JSONObject prop = obj.optJSONObject("properties");
            if (prop != null) {
                if (prop.has("hasall")) {
                    hierarchyDescriptor.setHasAll(prop.getBoolean("hasall"));
                }
                if (prop.has("defaultHierarchy")) {
                    hierarchyDescriptor.setDefaultHierarchy(prop.getBoolean("defaultHierarchy"));
                }
                if (prop.has("allmembername")) {
                    hierarchyDescriptor.setAllMemberName(prop.getString("allmembername"));
                }
            }

            Hierarchy hie = omInit.addHierarchy(dim, hierarchyDescriptor);

            if (obj.has("levels")) {
                JSONArray levels = obj.getJSONArray("levels");
                for (int l = 0; l < levels.length(); l++) {
                    JSONObject tmplev = levels.getJSONObject(l);
                    HierarchyLevelDescriptor levelDescriptor = new HierarchyLevelDescriptor();
                    levelDescriptor.setName(tmplev.getString("name"));
                    levelDescriptor.setBusinessColumn(currBM.getSimpleBusinessColumnByUniqueName(
                            tmplev.getJSONObject("column").getString("uniqueName")));
                    if (tmplev.has("leveltype")) {
                        levelDescriptor.setLevelType(tmplev.getString("leveltype"));
                    } else if (tmplev.has("properties")) {
                        for (int pr = 0; pr < tmplev.getJSONArray("properties").length(); pr++) {
                            JSONObject tmpPro = tmplev.getJSONArray("properties").getJSONObject(pr);
                            if (tmpPro.has(OlapModelPropertiesFromFileInitializer.LEVEL_TYPE)) {
                                levelDescriptor.setLevelType(
                                        tmpPro.getJSONObject(OlapModelPropertiesFromFileInitializer.LEVEL_TYPE)
                                                .getString("value"));
                            }
                        }
                    }
                    Level lev = omInit.addHierarchyLevel(hie, levelDescriptor);

                }

            }

        }

        JSONObject jsonModel = createJson(model);
        ObjectMapper mapper = new ObjectMapper();
        JsonNode patch = JsonDiff.asJson(mapper.readTree(oldJsonModel.toString()),
                mapper.readTree(jsonModel.toString()));

        return Response.ok(patch.toString()).build();
    }

    private void setModelName(BusinessModel businessModel, String modelName) {
        if ((modelName != null) && (modelName.length() > 0)) {
            businessModel.setName(modelName);
        }
    }

    private void setSchemaName(BusinessModel businessModel, String schemaName) {
        PhysicalModel physicalModel = businessModel.getPhysicalModel();
        if ((schemaName != null) && (schemaName.length() > 0)) {
            physicalModel.setSchema(schemaName);
        } else {
            physicalModel.setSchema(null);
        }

    }

    private void setCatalogName(BusinessModel businessModel, String catalogName) {
        PhysicalModel physicalModel = businessModel.getPhysicalModel();
        if ((catalogName != null) && (catalogName.length() > 0)) {
            physicalModel.setCatalog(catalogName);
        } else {
            physicalModel.setCatalog(null);
        }
    }

    private void applyBusinessClass(JsonNode newBM, Model model) {
        String name = newBM.get("name").textValue();
        String description = newBM.get("description").textValue();
        String table = newBM.get("physicalModel").textValue();
        Iterator<JsonNode> colIterator = newBM.get("selectedColumns").elements();

        BusinessModel bm = model.getBusinessModels().get(0);

        BusinessTable bt = BusinessModelFactory.eINSTANCE.createBusinessTable();
        PhysicalTable pt = model.getPhysicalModels().get(0).getTable(table);
        bt.setModel(bm);
        bm.getBusinessTables().add(bt);
        bt.setName(name);
        bt.setUniqueName(name.toLowerCase().replace(" ", "_"));
        bt.setDescription(description);
        bt.setPhysicalTable(pt);
        bt.setDescription(description);
        BusinessModelInitializer businessModelInitializer = new BusinessModelInitializer();

        while (colIterator.hasNext()) {
            JsonNode col = colIterator.next();
            String colName = col.textValue();
            businessModelInitializer.addColumn(pt.getColumn(colName), bt);
        }

        // adding table identifier if requested
        if (pt.getPrimaryKey() != null) {
            businessModelInitializer.addIdentifier(bt, bm);
        }

        businessModelInitializer.getPropertiesInitializer().addProperties(bt);

        // add outcome relationship
        List<PhysicalForeignKey> physicalForeignKeys = bt.getPhysicalTable().getForeignKeys();
        for (PhysicalForeignKey foreignKey : physicalForeignKeys) {
            for (BusinessTable businessTable : bm.getBusinessTables()) {
                businessModelInitializer.addRelationship(bt, businessTable, foreignKey);
            }
        }

        // add income relationship
        for (BusinessTable businessTable : bm.getBusinessTables()) {
            if (businessTable == bt)
                continue;
            List<PhysicalForeignKey> foreignKeys = businessTable.getPhysicalTable().getForeignKeys();
            for (PhysicalForeignKey foreignKey : foreignKeys) {
                businessModelInitializer.addRelationship(businessTable, bt, foreignKey);
            }
        }

    }

    private Model getModelWeb(String modelName, HttpServletRequest req) {
        IMetaModelsDAO businessModelsDAO = DAOFactory.getMetaModelsDAO();
        businessModelsDAO
                .setUserProfile((IEngUserProfile) req.getSession().getAttribute(IEngUserProfile.ENG_USER_PROFILE));
        Content metaModelContent = businessModelsDAO.loadActiveMetaModelWebContentByName(modelName);
        ByteArrayInputStream bis = new ByteArrayInputStream(metaModelContent.getFileModel());
        EmfXmiSerializer serializer = new EmfXmiSerializer();
        return serializer.deserialize(bis);
    }

    private void applyRelationships(JsonNode rel, BusinessModel bm) {
        BusinessRelationship br = BusinessModelFactory.eINSTANCE.createBusinessRelationship();
        bm.getRelationships().add(br);
        String uniqueName = rel.get("uniqueName").textValue();

        String sourceTableName = rel.get("sourceTableName").asText().toLowerCase();
        String destinationTableName = rel.get("destinationTableName").asText().toLowerCase();
        BusinessColumnSet sourceBcs = bm.getBusinessTableByUniqueName(sourceTableName);
        if (sourceBcs == null) {
            // check if is a business view
            sourceBcs = bm.getBusinessViewByUniqueName(sourceTableName);
        }

        br.setSourceTable(sourceBcs);

        BusinessColumnSet destBcs = bm.getBusinessTableByUniqueName(destinationTableName);
        if (destBcs == null) {
            // check if is a business view
            destBcs = bm.getBusinessViewByUniqueName(destinationTableName);
        }
        br.setDestinationTable(destBcs);

        if (rel.has("id"))
            br.setId(rel.get("id").textValue());
        if (rel.has("description"))
            br.setDescription(rel.get("description").textValue());
        if (rel.has("name"))
            br.setName(rel.get("name").textValue());

        br.setUniqueName(uniqueName);

        Iterator<JsonNode> sourceColsIterator = rel.get("sourceColumns").elements();
        while (sourceColsIterator.hasNext()) {
            JsonNode jsonNode = sourceColsIterator.next();
            BusinessColumn bc;
            if (jsonNode.isTextual()) {
                bc = sourceBcs.getSimpleBusinessColumnByUniqueName(jsonNode.asText());
            } else {
                bc = sourceBcs.getSimpleBusinessColumnByUniqueName(jsonNode.get("uniqueName").asText());
            }
            br.getSourceColumns().add(bc);
        }
        Iterator<JsonNode> destColsIterator = rel.get("destinationColumns").elements();
        while (destColsIterator.hasNext()) {
            JsonNode jsonNode = destColsIterator.next();
            BusinessColumn bc;
            if (jsonNode.isTextual()) {
                bc = destBcs.getSimpleBusinessColumnByUniqueName(jsonNode.asText());
            } else {
                bc = destBcs.getSimpleBusinessColumnByUniqueName(jsonNode.get("uniqueName").asText());
            }
            br.getDestinationColumns().add(bc);
        }
        // setting multiplicity and other properties
        if (rel.has("properties")) {
            Iterator<JsonNode> propIterator = rel.get("properties").elements();
            while (propIterator.hasNext()) {
                JsonNode jsonNode = propIterator.next();
                ModelPropertyType propType = bm.getPropertyType(jsonNode.get("key").textValue());
                br.setProperty(propType, jsonNode.get("value").textValue());
            }
        }
        // This field should be null (in relationship) so it is left unset
        // br.setPhysicalForeignKey(null);
    }

    private void applyDiff(JSONObject jsonRoot, Model model) throws SpagoBIException, IOException, JSONException {
        if (jsonRoot.has("diff")) {
            ObjectMapper mapper = new ObjectMapper();

            JsonNode patch = mapper.readTree(jsonRoot.getString("diff"));
            applyPatch(patch, model);
        }
    }

    void applyPatch(JsonNode patch, Model model) throws SpagoBIException {
        logger.debug("applyPatch:" + patch != null ? patch.toString() : "null");
        Iterator<JsonNode> elements = patch.elements();
        JXPathContext context = JXPathContextBuilder.newInstance(model).withFactory(new ModelPropertyFactory()).build();
        while (elements.hasNext()) {
            JsonNode jsonNode = elements.next();
            String operation = jsonNode.get("op").textValue();
            String path = jsonNode.path("path").textValue();

            if (path != null && toSkip(path, operation)) {
                logger.debug("skipping " + path);
                continue;
            }

            path = cleanPath(path);

            switch (operation.toUpperCase()) {
                case "ADD":
                    JsonNode node = jsonNode.get("value");
                    logger.debug("add " + node.asText());
                    addJson(node, path, context);
                    break;
                case "REMOVE":
                    remove(path, context);
                    break;
                case "REPLACE":
                    String value = jsonNode.get("value").asText();
                    replace(value, path, context);
                    break;
                case "MOVE":
                    String from = cleanPath(jsonNode.path("from").textValue());
                    logger.debug("moving from [" + from + "] to [" + path + "]");
                    Object obj = context.getPointer(from).getNode();
                    remove(from, context);
                    // addValue(obj, path, context);
                    replace(obj, path, context);
                    break;
                default:
                    throw new SpagoBIException("invalid json patch operation [" + operation + "]");
            }
        }
    }

    private boolean toSkip(String path, String operation) {
        if (path.equals("/datasourceId") || path.equals("/modelName") || path.equals("/physicalModels")
                || path.equals("/businessModels") || path.startsWith("/businessDomains") || path.contains("/physicalColumn/")
                || path.contains("/simpleBusinessColumns")
                || (path.contains("relationships") && !operation.equals("remove"))
                || path.contains("referencedColumns")) {
            logger.debug("skipping " + path);
            return true;
        }
        return false;
    }

    private void replace(Object value, String path, JXPathContext context) throws SpagoBIException {
        try {
            if (value instanceof TextNode)
                value = ((TextNode) value).asText();
            if (value == null || value.equals("null") || value instanceof NullNode)
                value = null;
            context.createPathAndSetValue(path, value);
        } catch (Throwable t) {
            //t.printStackTrace();
            logger.error("Error in replace", t);
            throw new SpagoBIException("Error in replace", t);
        }
    }

    private void remove(String path, JXPathContext context) throws SpagoBIException {
        if (path.matches(".*\\]$")) {
            int i = path.lastIndexOf("[");
            Pointer obj = context.getPointer(path);
            logger.debug("REMOVE > " + path + " > " + obj.getNode());
            Pointer coll = context.getPointer(path.substring(0, i));
            if (obj.getNode() instanceof SimpleBusinessColumnImpl) {
                ((SimpleBusinessColumnImpl) obj.getNode()).setIdentifier(false);
            }
            if (obj.getNode() instanceof BusinessRelationshipImpl) {
                ((BusinessRelationshipImpl) obj.getNode()).removeRelationship();
                return;
            }

            ((List<?>) coll.getNode()).remove(obj.getNode());
        } else {
            // TODO
            // throw new SpagoBIException("TODO operation \"remove\" not supported for single element");
        }
    }

    private void addJson(JsonNode obj, String topath, JXPathContext context) throws SpagoBIException {
        if (toSkip(topath, "add")) {
            logger.debug("skipping " + topath);
            return;
        }

        if (obj.isArray()) {
            logger.debug("isArray! " + obj);
            int i = 1;
            for (JsonNode jsonNode : obj) {
                addJson(jsonNode, topath + "[" + i + "]", context);
            }
        } else if (obj.isObject()) {

            // setting all key-values from json to eObject
            Iterator<Entry<String, JsonNode>> elementIterator = obj.fields();
            while (elementIterator.hasNext()) {
                Entry<String, JsonNode> ele = elementIterator.next();
                if (!PATCH_PROPERTY_NAME.matcher(ele.getKey()).matches()) {
                    throw new SpagoBIException("Invalid model patch property name");
                }
                addJson(ele.getValue(), topath + "/" + ele.getKey(), context);
            }
        } else {
            addValue(obj.textValue(), topath, context);
        }

    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void addValue(String obj, String topath, JXPathContext context) throws SpagoBIException {
        logger.debug("ADD > " + obj + " > " + topath);
        if (topath.endsWith("]")) {
            int i = topath.lastIndexOf("[");
            Pointer toColl = context.getPointer(topath.substring(0, i));
            if (toColl.getNode() instanceof List) {
                if (!((List) toColl.getNode()).contains(obj)) {
                    ((List) toColl.getNode()).add(obj);
                }
            }
        } else {
            replace(obj, topath, context);
        }
    }

    /**
     * Used to convert a path coming from a frontend jsonDiff in a path as expected by jxpath. Frontend model is something like {physicalModels:[...],
     * businessModels:[...]} and it has to be converted to backend model structure that is something like
     * {businessModels:[tables:[...]],businessModels:[businessTables:[...]]} Furthermore jsonDiff is zero-based numbering but jxpath is 1-based numbering Another
     * difference is that jsonDiff's notation used to select a property of a nth element of a collection is "parent/n/property" but jxpath does same selection in
     * this way "parent[n]/property"
     *
     * @param path
     * @return path cleaned
     */
    private String cleanPath(String path) throws SpagoBIException {
        if (path == null || !PATCH_PATH.matcher(path).matches()) {
            throw new SpagoBIException("Invalid model patch path");
        }
        path = path.replaceAll("^/physicalModels", "/businessModels/0/tables").replaceAll("^/businessModels",
                "/businessModels/0/businessTables");

        /*
         * This regular expression will clean the path for editing properties of a model to have something compatible with the xpath expression. I.e:
         *
         * /businessModels/0/columns/0/properties/7/behavioural.notEnabledRoles/value
         *
         * will be changed to:
         *
         * /businessModels/0/columns/0/properties/7/value/value
         *
         * So the property name is replaced by "value"
         *
         */
        if (path.contains("properties")) {
            String regex = "(?<=properties\\/\\d{1,10}\\/).*?(?=\\/value)";
            Pattern pattern = Pattern.compile(regex);
            Matcher matcher = pattern.matcher(path);
            path = matcher.replaceAll("value");
        }
        Matcher m = PATCH_INDEX.matcher(path);
        StringBuffer s = new StringBuffer();
        try {
            while (m.find()) {
                m.appendReplacement(s, "[" + Math.addExact(Integer.parseInt(m.group(1)), 1) + "]");
            }
        } catch (NumberFormatException | ArithmeticException e) {
            throw new SpagoBIException("Invalid model patch index", e);
        }
        m.appendTail(s);
        return s.toString();
    }

    // Shared serializer: the same /businessDomains representation is used by
    // the complete model JSON and by the lightweight saveBusinessDomain path.
    private static JSONArray createBusinessDomainsJson(BusinessModel businessModel) throws JSONException {
        JSONArray businessDomainsJson = new JSONArray();
        for (BusinessDomain businessDomain : businessModel.getDomains()) {
            if (businessDomain != null) {
                JSONObject domainJson = new JSONObject();
                domainJson.put("id", businessDomain.getId());
                domainJson.put("name", businessDomain.getName());
                domainJson.put("uniqueName", businessDomain.getUniqueName());
                domainJson.put("description", businessDomain.getDescription());

                JSONArray domainTablesJson = new JSONArray();
                for (BusinessColumnSet businessColumnSet : businessDomain.getTables()) {
                    domainTablesJson.put(businessColumnSet.getUniqueName());
                }
                domainJson.put("tables", domainTablesJson);
                businessDomainsJson.put(domainJson);
            }
        }
        return businessDomainsJson;
    }

    public static JSONObject createJson(Model model) throws JSONException {
        JSONObject translatedModel = new JSONObject();
        Map<String, Integer> physicalTableMap = new HashMap<>();
        BusinessModel businessModel = model.getBusinessModels().get(0);

        JSONArray physicalModelJson = new JSONArray();
        EList<PhysicalTable> physicalTables = model.getPhysicalModels().get(0).getTables();
        for (int j = 0; j < physicalTables.size(); j++) {
            PhysicalTable physicalTable = physicalTables.get(j);
            physicalModelJson.put(new JSONObject(JsonConverter.objectToJson(physicalTable, physicalTable.getClass())));
            physicalTableMap.put(physicalTable.getName(), j);
        }

        JSONArray businessModelJson = new JSONArray();
        Iterator<BusinessTable> businessModelsIterator = businessModel.getBusinessTables().iterator();
        while (businessModelsIterator.hasNext()) {
            BusinessTable curr = businessModelsIterator.next();
            String tabelName = curr.getPhysicalTable().getName();
            JSONObject bmJson = new JSONObject(JsonConverter.objectToJson(curr, curr.getClass()));
            bmJson.put("physicalTable", new JSONObject().put("physicalTableIndex", physicalTableMap.get(tabelName)));
            businessModelJson.put(bmJson);
        }

        JSONArray businessViewJson = new JSONArray();
        List<BusinessView> businessViews = businessModel.getBusinessViews();
        for (int j = 0; j < businessViews.size(); j++) {
            BusinessView businessView = businessViews.get(j);
            JSONObject bcJson = new JSONObject(JsonConverter.objectToJson(businessView, businessView.getClass()));

            List<PhysicalTable> ptList = businessView.getPhysicalTables();
            JSONArray ptL = new JSONArray();
            for (PhysicalTable pt : ptList) {
                ptL.put(new JSONObject().put("physicalTableIndex", physicalTableMap.get(pt.getName())));
            }
            bcJson.put("physicalTables", ptL);
            businessViewJson.put(bcJson);
        }

        JSONArray businessDomainsJson = createBusinessDomainsJson(businessModel);

        JSONArray olapModelJson = new JSONArray();
        Iterator<OlapModel> olapIterator = model.getOlapModels().iterator();
        while (olapIterator.hasNext()) {
            OlapModel olapModel = olapIterator.next();
            JSONObject omJson = new JSONObject(JsonConverter.objectToJson(olapModel, olapModel.getClass()));

            JSONArray dimension = omJson.getJSONArray("dimensions");
            for (int i = 0; i < dimension.length(); i++) {
                JSONObject currDim = dimension.getJSONObject(i);
                currDim.put("table", currDim.getJSONObject("table").getString("uniqueName"));

                JSONArray hier = currDim.getJSONArray("hierarchies");
                for (int h = 0; h < hier.length(); h++) {
                    JSONObject currHier = hier.getJSONObject(h);
                    currHier.put("table", currHier.getJSONObject("table").getString("uniqueName"));
                }

            }

            olapModelJson.put(omJson);
        }
        translatedModel.put("physicalModels", physicalModelJson);
        translatedModel.put("businessModels", businessModelJson);
        translatedModel.put("businessViews", businessViewJson);
        translatedModel.put("businessDomains", businessDomainsJson);
        translatedModel.put("olapModels", olapModelJson);
        return translatedModel;
    }

    @SuppressWarnings("unchecked")
    private Model createEmptyModel(JSONObject json) throws JSONException {
        Assert.assertTrue(json.has("datasourceId"), "datasourceId is mandatory");
        Assert.assertTrue(json.has("physicalModels"), "physicalModels is mandatory");
        Assert.assertTrue(json.has("businessModels"), "businessModels is mandatory");

        Integer dsId = json.getInt("datasourceId");
        String modelName = json.optString("modelName", DEFAULT_MODEL_NAME);
        List<String> physicalModels = (List<String>) JsonConverter.jsonToObject(json.getString("physicalModels"),
                List.class);
        List<String> businessModels = (List<String>) JsonConverter.jsonToObject(json.getString("businessModels"),
                List.class);

        Model model = ModelFactory.eINSTANCE.createModel();
        model.setName(modelName);

        PhysicalModelInitializer physicalModelInitializer = new PhysicalModelInitializer();
        physicalModelInitializer.setRootModel(model);
        PhysicalModel physicalModel = physicalModelInitializer.initialize(dsId, physicalModels);

        List<PhysicalTable> physicalTableToIncludeInBusinessModel = new ArrayList<>();
        for (int i = 0; i < businessModels.size(); i++) {
            physicalTableToIncludeInBusinessModel.add(physicalModel.getTable(businessModels.get(i)));
        }
        PhysicalTableFilter physicalTableFilter = new PhysicalTableFilter(physicalTableToIncludeInBusinessModel);
        BusinessModelInitializer businessModelInitializer = new BusinessModelInitializer();
        businessModelInitializer.initialize(modelName, physicalTableFilter, physicalModel);

        return model;
    }

    @SuppressWarnings("rawtypes")
    public static byte[] extractSbiModelFromJar(Content content) {
        byte[] contentBytes = content.getContent();

        JarFile jar = null;
        FileOutputStream output = null;
        java.io.InputStream is = null;

        try {
            UUID uuidObj = UUID.randomUUID();
            String idCas = uuidObj.toString().replaceAll("-", "");
            logger.debug("create temp file for jar");
            String path = System.getProperty("java.io.tmpdir") + System.getProperty("file.separator") + idCas + ".jar";
            logger.debug("temp file for jar " + path);
            File filee = new File(path);
            output = new FileOutputStream(filee);
            IOUtils.write(contentBytes, output);

            jar = new JarFile(filee);
            logger.debug("jar file created ");

            Enumeration enumEntries = jar.entries();



            int thresholdEntries = 10000;
            int thresholdSize = 100_000_000; // 100MB
            double thresholdRatio = 4;
            long totalSizeArchive = 0;
            int totalEntryArchive = 0;

            while (enumEntries.hasMoreElements()) {

                JarEntry fileEntry = (java.util.jar.JarEntry) enumEntries.nextElement();
                java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                java.io.BufferedOutputStream bos = new java.io.BufferedOutputStream(baos);
                totalEntryArchive++;

                if (totalEntryArchive > thresholdEntries) {
                    // too many entries in the archive, looks like a Zip Bomb Attack
                    bos.close();
                    throw new IOException("the model file could not be taken by datamart.jar due to error ");
                }


                int nBytes;
                byte[] buffer = new byte[2048];
                int totalSizeEntry = 0;

                logger.debug("jar content " + fileEntry.getName());

               if (fileEntry.getName().endsWith("sbimodel")) {
                    logger.debug("found model file " + fileEntry.getName());
                    is = jar.getInputStream(fileEntry);

                    while ((nBytes = is.read(buffer)) > 0) { // Compliant
                        totalSizeEntry += nBytes;
                        totalSizeArchive += nBytes;

                        double compressionRatio = (double) totalSizeEntry / fileEntry.getCompressedSize();
                        if (compressionRatio > thresholdRatio || totalSizeArchive > thresholdSize) {
                            // ratio between compressed and uncompressed data is highly suspicious, looks like a Zip Bomb Attack
                            bos.close();
                            throw new IOException("the model file could not be taken by datamart.jar due to error ");
                        }

                        if (nBytes == 1024)
                            bos.write(buffer);
                        else
                            bos.write(buffer, 0, nBytes);
                    }

                    bos.flush();
                    byte[] ret = baos.toByteArray();
                    bos.close();
                    return ret;
                }
            }
        } catch (IOException e1) {
            logger.error("the model file could not be taken by datamart.jar due to error ", e1);
            return null;
        } finally {
            try {

                if (jar != null)
                    jar.close();
                if (output != null)
                    output.close();
                if (is != null)
                    is.close();
            } catch (IOException e) {
                logger.error("error in closing streams");
            }
            logger.debug("OUT");
        }
        logger.error("the model file could not be taken by datamart.jar");
        return null;

    }

    private void setProfileDialectThreadLocal(Model model) {
        try {
            // String name = model.getPhysicalModels().get(0).getDatabaseName();
            // IDataSource dataSource = model.getPhysicalModels().get(0).getDatabaseName();
            // IDataBase db = DataBaseFactory.getDataBase(dataSource);
            String dbType = model.getPhysicalModels().get(0).getDatabaseName();
            DbTypeThreadLocal.setDbType(dbType);
        } catch (Exception e) {
            logger.error("Error in recovering db type name and setting thread local");
        }

        JSONObject jsonObjVariable = new CustomizedFunctionsReader().getJSONCustomFunctionsVariable(getUserProfile());
        CustomFunctionsSingleton.getInstance().setCustomizedFunctionsJSON(jsonObjVariable);
    }
}
