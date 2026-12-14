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
package ortus.boxlang.modules.orm.hibernate.facade;

import java.util.Map;

import org.hibernate.persister.entity.EntityPersister;

/**
 * The Hibernate 5 {@code SessionFactory} entity metadata calls, which Hibernate 6 removed, kept on the session factory that
 * {@code ormGetSessionFactory()} returns.
 * <p>
 * {@link FacadeAwareHibernate} adds this interface to the session factory proxy and answers each call itself, because the real
 * Hibernate session factory no longer has these methods. The answer is the entity's {@link EntityPersister}: it has the
 * Hibernate 5 {@code ClassMetadata} methods ({@code getPropertyNames()}, {@code getPropertyTypes()},
 * {@code getPropertyType( name )}, {@code hasIdentifierProperty()}, {@code getIdentifierPropertyName()},
 * {@code getIdentifierType()}, {@code getEntityName()}, ...). Code written for Hibernate 5 (cborm 5, mementifier) keeps working.
 * New code should use {@code getMappingMetamodel().getEntityDescriptor( name )}.
 *
 * @since 2.1.1
 */
public interface LegacyClassMetadata {

	/**
	 * The metadata of an entity, by its BoxLang entity name.
	 *
	 * @param entityName The BoxLang or Hibernate entity name.
	 *
	 * @return The entity's persister, or {@code null} when the name is not an entity, as in Hibernate 5.
	 */
	EntityPersister getClassMetadata( String entityName );

	/**
	 * The metadata of an entity, by its Java class.
	 *
	 * @param entityClass The entity's Java class.
	 *
	 * @return The entity's persister, or {@code null} when the class is not an entity, as in Hibernate 5.
	 */
	EntityPersister getClassMetadata( Class<?> entityClass );

	/**
	 * The metadata of every entity of the session factory.
	 *
	 * @return The persisters keyed by BoxLang entity name.
	 */
	Map<String, EntityPersister> getAllClassMetadata();
}
