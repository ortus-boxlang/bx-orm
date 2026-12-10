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
package ortus.boxlang.modules.orm.config;

import static com.google.common.truth.Truth.assertThat;

import java.nio.file.Paths;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import ortus.boxlang.runtime.BoxRuntime;
import ortus.boxlang.runtime.context.RequestBoxContext;
import ortus.boxlang.runtime.context.ScriptingRequestBoxContext;
import ortus.boxlang.runtime.modules.ModuleRecord;
import ortus.boxlang.runtime.scopes.IScope;
import ortus.boxlang.runtime.scopes.Key;
import ortus.boxlang.runtime.scopes.VariablesScope;

/**
 * BLMODULES-338: with no dialect configured, an ORM application on MariaDB through the MySQL driver (bx-mysql) boots
 * and picks the MariaDB dialect.
 * <p>
 * MySQL Connector/J reads reserved words from {@code information_schema.KEYWORDS.RESERVED}, a column MariaDB does not
 * have, and Hibernate 7 reads those words while it chooses the dialect. Like {@link MariaDBDialectBootTest} this needs a
 * MariaDB server, so it runs only when {@code ORM_TEST_MARIADB} is {@code true}.
 */
@EnabledIfEnvironmentVariable( named = "ORM_TEST_MARIADB", matches = "true" )
@TestInstance( TestInstance.Lifecycle.PER_CLASS )
public class MariaDBAutoDialectBootTest {

	private static final Key	APP_NAME	= Key.of( "BXORMMariaDBAutoDialectTest" );
	private static final Key	MYSQL		= Key.of( "bx-mysql" );

	private BoxRuntime			instance;
	private RequestBoxContext	context;
	private IScope				variables;

	/**
	 * Load the bx-mysql driver and the ORM module, then start the test application that sets no dialect.
	 */
	@BeforeAll
	public void setUp() {
		instance = BoxRuntime.getInstance( false );
		load( MYSQL, "./src/test/resources/modules/bx-mysql" );
		load( ortus.boxlang.modules.orm.config.ORMKeys.moduleName, "./build/module" );

		context = new ScriptingRequestBoxContext( instance.getRuntimeContext(), false );
		RequestBoxContext.setCurrent( context );
		context.loadApplicationDescriptor( Paths.get( "src/test/resources/mariadbAutoApp/index.bxs" ).toAbsolutePath().toUri() );
		context.getApplicationListener().onRequestStart( context, null );
		variables = context.getScopeNearby( VariablesScope.name );
	}

	/**
	 * Register and activate a module from a directory, unless it is already loaded.
	 *
	 * @param name The module name.
	 * @param path The module directory.
	 */
	private void load( Key name, String path ) {
		if ( !this.instance.getModuleService().hasModule( name ) ) {
			ModuleRecord moduleRecord = new ModuleRecord( Paths.get( path ).toAbsolutePath().toString() );
			this.instance.getModuleService().getRegistry().put( name, moduleRecord );
			moduleRecord
			    .loadDescriptor( this.instance.getRuntimeContext() )
			    .register( this.instance.getRuntimeContext() )
			    .activate( this.instance.getRuntimeContext() );
		}
	}

	/**
	 * End the request and shut down the test application.
	 */
	@AfterAll
	public void teardown() {
		if ( context != null ) {
			context.getApplicationListener().onRequestEnd( context, null );
			RequestBoxContext.removeCurrent();
			context.shutdown();
		}
		instance.getApplicationService().shutdownApplication( APP_NAME );
	}

	/**
	 * The application boots with the MariaDB dialect, and an entity saved in a transaction can be queried back.
	 */
	@DisplayName( "It boots on MariaDB through the MySQL driver with no dialect, using the MariaDB dialect" )
	@Test
	public void testAutoDialect() {
		// @formatter:off
		instance.executeSource( """
			dialect = ormGetSessionFactory().getJdbcServices().getDialect().getClass().getSimpleName();
			transaction {
				entitySave( entityNew( "AutoGadget", { name : "Widget" } ) );
			}
			found = ormExecuteQuery( "SELECT g.name FROM AutoGadget g WHERE g.name = 'Widget'" ).len();
		""", context );
		// @formatter:on
		assertThat( variables.getAsString( Key.of( "dialect" ) ) ).isEqualTo( "MariaDBDialect" );
		assertThat( variables.get( Key.of( "found" ) ) ).isEqualTo( 1 );
	}
}
