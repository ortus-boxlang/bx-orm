/**
 * [BoxLang]
 *
 * Copyright [2023] [Ortus Solutions, Corp]
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ortus.boxlang.modules.orm.bifs;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import ortus.boxlang.runtime.scopes.Key;
import ortus.boxlang.runtime.types.exceptions.DatabaseException;
import tools.BaseORMTest;

public class ORMGetSessionFactoryTest extends BaseORMTest {

	@DisplayName( "It can get the default ORM session factory" )
	@Test
	public void testORMGetSessionFactory() {
		// @formatter:off
		instance.executeSource( """
			result = ormGetSessionFactory();
		""", context );
		// @formatter:on

		assertThat( variables.get( result ) ).isNotNull();

		// Classloader hell means we can't compare the two factories directly
		// assertInstanceOf( SessionFactoryImpl.class, variables.get( result ) );
	}

	@DisplayName( "It can get the entity metadata record through the session factor" )
	@Test
	public void testEntitySessionMetadata() {
		// @formatter:off
		// Hibernate 6+ removed SessionFactory.getClassMetaData(); entity metadata now lives on the EntityPersister,
		// reached via the mapping metamodel. This is the path cborm will use once it is updated for Hibernate 7.
		instance.executeSource( """
			metamodel = ormGetSessionFactory().getMappingMetamodel();
			result = metamodel.getEntityDescriptor( "cbAuthor" );
			result2 = metamodel.getEntityDescriptor( "cbContent" );
			tableName = result.getTableName();
			discriminatorColumn = result2.getDiscriminatorColumnName();
		""", context );
		// @formatter:on
		assertThat( variables.get( result ) ).isNotNull();
		assertThat( variables.getAsString( Key.of( "tableName" ) ) ).isEqualTo( "users" );
		assertThat( variables.getAsString( Key.of( "discriminatorColumn" ) ) ).isEqualTo( "contentType" );
	}

	@DisplayName( "It keeps the Hibernate 5 getClassMetadata( entityName ) call on the session factory" )
	@Test
	public void testGetClassMetadata() {
		// @formatter:off
		// Hibernate 6+ removed SessionFactory.getClassMetadata(). cborm 5 and mementifier still call it, so the wrapped
		// session factory answers it with the entity's persister, which has the ClassMetadata methods.
		instance.executeSource( """
			factory      = ormGetSessionFactory();
			md           = factory.getClassMetadata( "cbAuthor" );
			mdAnyCase    = factory.getClassMetaData( "cbAuthor" );
			sessionMd    = ormGetSession().getSessionFactory().getClassMetadata( "cbAuthor" );
			unknownMd    = factory.getClassMetadata( "doesNotExist" );
			entityName   = md.getEntityName();
			idName       = md.getIdentifierPropertyName();
			hasId        = md.hasIdentifierProperty();
			isComposite  = md.getIdentifierType().isComponentType();
			propertyList = arrayToList( md.getPropertyNames() );
			typeNames    = md.getPropertyTypes().map( ( t ) => t.getClass().getSimpleName() );
			firstName    = md.getPropertyType( "firstName" );
			allMd        = factory.getAllClassMetadata().containsKey( "cbAuthor" );
		""", context );
		// @formatter:on
		assertThat( variables.get( Key.of( "md" ) ) ).isNotNull();
		assertThat( variables.get( Key.of( "mdAnyCase" ) ) ).isNotNull();
		assertThat( variables.get( Key.of( "sessionMd" ) ) ).isNotNull();
		// As in Hibernate 5: no metadata for a name that is not an entity
		assertThat( variables.get( Key.of( "unknownMd" ) ) ).isNull();
		assertThat( variables.getAsString( Key.of( "entityName" ) ) ).isEqualTo( "cbAuthor" );
		assertThat( variables.getAsString( Key.of( "idName" ) ) ).isEqualTo( "authorID" );
		assertThat( variables.get( Key.of( "hasId" ) ) ).isEqualTo( true );
		assertThat( variables.get( Key.of( "isComposite" ) ) ).isEqualTo( false );
		assertThat( variables.getAsString( Key.of( "propertyList" ) ) ).contains( "firstName" );
		// The collection properties mementifier excludes by type name keep their Hibernate 5 type names
		assertThat( variables.getAsArray( Key.of( "typeNames" ) ).stream().map( String::valueOf ).toList() ).contains( "BagType" );
		assertThat( variables.get( Key.of( "firstName" ) ) ).isNotNull();
		// Keyed by BoxLang entity name
		assertThat( variables.get( Key.of( "allMd" ) ) ).isEqualTo( true );
	}

	@DisplayName( "It gives mementifier's default includes from getClassMetadata()" )
	@Test
	public void testMementifierDefaultIncludes() {
		// @formatter:off
		// The same calls as mementifier's $buildOrmIncludes(), reached through cborm 5's getEntityMetadata()
		instance.executeSource( """
			entityMd = ormGetSessionFactory().getClassMetaData( "cbAuthor" );
			types    = entityMd.getPropertyTypes();
			typeMap  = arrayReduce(
				entityMd.getPropertyNames(),
				function( mdTypes, propertyName, index ){
					arguments.mdTypes[ arguments.propertyName ] = types[ index ].getClass().getName();
					return arguments.mdTypes;
				},
				{}
			);
			defaultIncludes = typeMap
				.keyArray()
				.filter( function( propertyName ){
					switch ( listLast( typeMap[ arguments.propertyName ], "." ) ) {
						case "BagType":
						case "OneToManyType":
						case "ManyToManyType":
						case "ManyToOneType":
						case "OneToOneType":
						case "BinaryType": {
							return false;
						}
						default: {
							return true;
						}
					}
				} );
			if ( entityMd.hasIdentifierProperty() ) {
				arrayAppend( defaultIncludes, entityMd.getIdentifierPropertyName() );
			}
			result = arrayToList( defaultIncludes );
		""", context );
		// @formatter:on
		String result = variables.getAsString( Key.of( "result" ) );
		assertThat( result ).contains( "firstName" );
		assertThat( result ).contains( "authorID" );
		// The to-many properties are left out
		assertThat( result ).doesNotContain( "pages" );
		assertThat( result ).doesNotContain( "entries" );
	}

	@DisplayName( "It throws if the named datasource does not exist" )
	@Test
	public void testBadDSN() {
		assertThrows(
		    DatabaseException.class,
		    () -> instance.executeSource( "result = ormGetSessionFactory( 'nonexistentDSN' )", context )
		);
	}

	@DisplayName( "It can get the session factory from a named datasource" )
	@Test
	public void testNamedDatasource() {
		// @formatter:off
		instance.executeSource( """
			defaultFactory       = ormGetSessionFactory();
			namedFactory         = ormGetSessionFactory( 'dsn2' );
			isSameSessionFactory = defaultFactory == namedFactory;
		""", context );
		// @formatter:on

		instance.executeSource( "result = ormGetSessionFactory( 'dsn2' )", context );

		assertThat( variables.get( Key.of( "defaultFactory" ) ) ).isNotNull();
		assertThat( variables.get( Key.of( "namedFactory" ) ) ).isNotNull();

		// Classloader hell means we can't compare the two factories directly
		// assertInstanceOf( SessionFactoryImpl.class, variables.get( Key.of( "defaultFactory" ) ) );
		// assertInstanceOf( SessionFactoryImpl.class, variables.get( Key.of( "namedFactory" ) ) );

		assertThat( variables.getAsBoolean( Key.of( "isSameSessionFactory" ) ) ).isFalse();
	}
}